package com.liteerp.faq;

import com.liteerp.common.context.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 准入门禁：在敏感词、本地话术、远程调用之前，先判"这个通道现在让不让这个人问"。
 *
 * <p>顺序固定：通道启停 → 登录 → 角色 → 服务时段 → 每分钟 → 每天 → 会话轮次。
 * 每一条都短路，命中即返回固定话术；被围栏拒掉的请求不会消耗平台额度，
 * 也不会写答案缓存。判定是纯内存操作，唯一的外部读是围栏配置快照。</p>
 *
 * <p>计数在单机内存里：当前是单实例部署，够用。多实例时分钟级与日级额度都要换共享计数，
 * 这一点在部署文档里标注，不在本批实现——做一个"看着能限其实限不住"的分布式限流更危险。</p>
 */
@Service
public class CsGateService {

    private static final Logger log = LoggerFactory.getLogger(CsGateService.class);

    /** 命中原因；前端按这个决定是提示、禁用输入还是隐藏入口。 */
    public static final String REASON_OK = "OK";
    public static final String REASON_CHANNEL_OFF = "FENCE_CHANNEL_OFF";
    public static final String REASON_UNAUTHENTICATED = "FENCE_UNAUTHENTICATED";
    public static final String REASON_ROLE_DENIED = "FENCE_ROLE_DENIED";
    public static final String REASON_OUT_OF_WINDOW = "FENCE_OUT_OF_WINDOW";
    public static final String REASON_USER_RATE = "FENCE_USER_RATE";
    public static final String REASON_USER_DAILY = "FENCE_USER_DAILY";
    public static final String REASON_SESSION_ROUNDS = "FENCE_SESSION_ROUNDS";

    /**
     * @param allowed        是否放行
     * @param reason         命中原因，放行时为 {@link #REASON_OK}
     * @param reply          不给过的原因话术，放行时为 null
     * @param fence          本通道生效的围栏，前端展示剩余次数用
     * @param channel        规范化后的通道
     * @param remainingToday 今日剩余次数；-1 表示不限
     */
    public record Result(boolean allowed, String reason, String reply, CsFence fence, String channel,
                         int remainingToday) {

        static Result allow(CsFence fence, String channel, int remainingToday) {
            return new Result(true, REASON_OK, null, fence, channel, remainingToday);
        }

        static Result deny(String reason, String reply, CsFence fence, String channel) {
            return deny(reason, reply, fence, channel, 0);
        }

        static Result deny(String reason, String reply, CsFence fence, String channel, int remainingToday) {
            return new Result(false, reason, reply, fence, channel, remainingToday);
        }
    }

    private final CsFenceService fenceService;
    /** 每分钟窗口：tenant:user → 最近一分钟的放行时间戳。 */
    private final Map<String, Deque<Long>> minuteWindows = new ConcurrentHashMap<>();
    /** 每日计数：tenant:user:yyyy-MM-dd → 次数。 */
    private final Map<String, Integer> dayCounters = new ConcurrentHashMap<>();
    /** 会话轮次：tenant:sessionId → 轮次。 */
    private final Map<String, Integer> sessionRounds = new ConcurrentHashMap<>();

    public CsGateService(CsFenceService fenceService) {
        this.fenceService = fenceService;
    }

    /** 当前请求的准入判定：会消耗额度。 */
    public Result check(String channel, String sessionId) {
        return evaluate(channel, sessionId, true);
    }

    /**
     * 只读探测：状态接口用。
     *
     * <p>前端加载页面就会调一次状态，如果这里也计数，用户什么都没问额度就少一格。
     * 所以 inspect 只判"能不能显示入口、现在是不是服务时段"，不写计数器。</p>
     */
    public Result inspect(String channel) {
        return evaluate(channel, null, false);
    }

    private Result evaluate(String channel, String sessionId, boolean consume) {
        long tenantId = tenantId();
        String key = channel == null || channel.isBlank()
                ? CsFence.WEB_WIDGET : channel.trim().toUpperCase();
        CsFence fence = fenceService.get(tenantId, key);

        if (!fence.enabled()) {
            return Result.deny(REASON_CHANNEL_OFF, fence.fenceReply(), fence, key);
        }

        Long userId = TenantContext.getUserId();
        if (fence.requireLogin() && userId == null) {
            return Result.deny(REASON_UNAUTHENTICATED, "请先登录后再使用智能客服。", fence, key);
        }

        if (!fence.roleAllowed(currentRoles())) {
            return Result.deny(REASON_ROLE_DENIED, "当前账号没有使用这个通道的权限，需要的话找管理员开通。",
                    fence, key);
        }

        if (!fence.withinServiceWindow(LocalTime.now())) {
            return Result.deny(REASON_OUT_OF_WINDOW,
                    "智能客服的服务时间是 " + fence.serviceFrom() + "–" + fence.serviceTo()
                            + "，现在不在服务时段。常见问题可以先看「使用手册」。", fence, key);
        }

        long user = userId == null ? 0L : userId;
        int limitPerDay = fence.userPerDay();
        int used = limitPerDay > 0 ? currentDayCount(tenantId, user) : 0;

        int limitPerMinute = fence.userPerMinute();
        if (limitPerMinute > 0) {
            // 探测与消耗分开：状态接口不能因为"看一眼"就占掉一格额度
            boolean over = consume
                    ? !acquireMinute(tenantId + ":" + user, limitPerMinute)
                    : minuteWindowFull(tenantId + ":" + user, limitPerMinute);
            if (over) {
                // 被分钟限额挡住时当前这次没扣日额度，剩余次数要如实报给前端
                int left = limitPerDay > 0 ? Math.max(0, limitPerDay - used) : -1;
                return Result.deny(REASON_USER_RATE,
                        "问得有点快，先歇一分钟。这期间常见问题我仍然可以直接答。", fence, key, left);
            }
        }

        if (limitPerDay > 0 && used >= limitPerDay) {
            return Result.deny(REASON_USER_DAILY, "今天的提问次数用完了，明天再来。急事可以走「意见反馈」。",
                    fence, key, 0);
        }
        int remaining = limitPerDay > 0 ? Math.max(0, limitPerDay - used - (consume ? 1 : 0)) : -1;

        int maxRounds = fence.maxRounds();
        if (consume && maxRounds > 0 && sessionId != null && !sessionId.isBlank()
                && sessionRounds.getOrDefault(tenantId + ":" + sessionId, 0) >= maxRounds) {
            return Result.deny(REASON_SESSION_ROUNDS,
                    "这轮对话已经够长了，开个新会话继续问吧。", fence, key);
        }

        if (!consume) {
            return Result.allow(fence, key, remaining);
        }
        // 计数发生在护栏之前：顺序是围栏 → 敏感词，所以被词拦下的问题也算一次提问。
        // 这是"先限额再审内容"的取舍：宁可多扣一次，也不让刷敏感词的人绕过频次限制
        if (limitPerDay > 0) {
            increaseDayCount(tenantId, user);
        }
        if (maxRounds > 0 && sessionId != null && !sessionId.isBlank()) {
            if (sessionRounds.size() > 5000) {
                // 会话 id 由前端生成，不清理会随浏览器数量无限长；这里只做粗粒度兜底
                sessionRounds.clear();
            }
            sessionRounds.merge(tenantId + ":" + sessionId, 1, Integer::sum);
        }
        return Result.allow(fence, key, remaining);
    }

    /** 配置变更或测试用：清空所有计数。 */
    public void clearCounters() {
        minuteWindows.clear();
        dayCounters.clear();
        sessionRounds.clear();
    }

    // ==================== 内部 ====================

    private boolean acquireMinute(String key, int limit) {
        long now = System.currentTimeMillis();
        long floor = now - 60_000L;
        if (minuteWindows.size() > 5000) {
            // 空闲用户的队列早已清空，键却还在；量大了顺手把空队列摘掉
            minuteWindows.entrySet().removeIf(entry -> {
                Deque<Long> window = entry.getValue();
                synchronized (window) {
                    return window.isEmpty();
                }
            });
        }
        Deque<Long> window = minuteWindows.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (window) {
            while (!window.isEmpty() && window.peekFirst() < floor) {
                window.pollFirst();
            }
            if (window.size() >= limit) {
                return false;
            }
            window.addLast(now);
            return true;
        }
    }

    /** 只读判断：这一分钟的窗口是否已经排满。会顺手清掉过期时间戳，但不加入新记录。 */
    private boolean minuteWindowFull(String key, int limit) {
        long floor = System.currentTimeMillis() - 60_000L;
        Deque<Long> window = minuteWindows.get(key);
        if (window == null) {
            return false;
        }
        synchronized (window) {
            while (!window.isEmpty() && window.peekFirst() < floor) {
                window.pollFirst();
            }
            return window.size() >= limit;
        }
    }

    private int currentDayCount(long tenantId, long userId) {
        String day = LocalDate.now().toString();
        evictStaleDays(day);
        return dayCounters.getOrDefault(tenantId + ":" + userId + ":" + day, 0);
    }

    private void increaseDayCount(long tenantId, long userId) {
        String day = LocalDate.now().toString();
        dayCounters.merge(tenantId + ":" + userId + ":" + day, 1, Integer::sum);
    }

    /** 跨天后清掉昨天的键，避免长期运行把内存耗在这些计数器上。 */
    private void evictStaleDays(String today) {
        if (dayCounters.size() < 2000) {
            return;
        }
        dayCounters.keySet().removeIf(key -> !key.endsWith(":" + today));
    }

    private static List<String> currentRoles() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || authentication.getAuthorities() == null) {
            return List.of();
        }
        List<String> roles = new ArrayList<>();
        for (GrantedAuthority authority : authentication.getAuthorities()) {
            String value = authority.getAuthority();
            if (value != null && value.startsWith("ROLE_")) {
                roles.add(value);
            }
        }
        return roles;
    }

    private static long tenantId() {
        Long tenantId = TenantContext.getTenantId();
        return tenantId == null ? 0L : tenantId;
    }
}
