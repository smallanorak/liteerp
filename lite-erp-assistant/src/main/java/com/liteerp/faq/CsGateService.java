package com.liteerp.faq;

import com.liteerp.common.context.TenantContext;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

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
 * <p>拆成两段：{@link #admit} 只判通道启停 → 登录 → 角色 → 服务时段，{@link #consume}
 * 再判每分钟 → 每天 → 会话轮次并计数。中间夹着敏感词与本地话术：被词拦下的提问
 * 不扣次数，但通道关闭时也不会先跑去判词。每一条都短路，命中即返回固定话术。</p>
 *
 * <p>日额度走 {@link CsQuotaStore}：默认内存，单实例够用；配 {@code liteerp.cs.quota.store=jdbc}
 * 后多实例共用数据库计数。分钟窗口与会话轮次仍是进程内——它们只用来削峰，
 * 不需要跨实例精确。主体由 {@link CsSubject} 区分：登录用户与对外凭据各算各的额度。</p>
 */
@Service
public class CsGateService {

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
    private final CsQuotaStore quotaStore;
    /** 每分钟窗口：tenant:subject → 最近一分钟的放行时间戳。 */
    private final Map<String, Deque<Long>> minuteWindows = new ConcurrentHashMap<>();
    /** 会话轮次：tenant:sessionId → 轮次。 */
    private final Map<String, Integer> sessionRounds = new ConcurrentHashMap<>();

    public CsGateService(CsFenceService fenceService, CsQuotaStore quotaStore) {
        this.fenceService = fenceService;
        this.quotaStore = quotaStore;
    }

    /** 准入判定分三步，调用方按顺序用：先看通道能不能进，再看话术拦不拦，最后才扣额度。 */
    public enum Mode {
        /** 只判通道、登录、角色、时段，不碰计数器。 */
        ADMIT,
        /** 扣额度：分钟窗口、日额度、会话轮次，全部通过才计数。 */
        CONSUME,
        /** 只读探测：和 CONSUME 同样的判定，但不写计数器。状态接口用。 */
        INSPECT
    }

    /**
     * 通道级准入：不消耗额度。
     *
     * <p>放在敏感词之前，是为了"通道关了就别答话"；额度放在敏感词之后，
     * 是为了被词拦下的提问不扣次数——用户打错字不该算一次咨询。</p>
     */
    public Result admit(String channel) {
        return evaluate(channel, null, Mode.ADMIT);
    }

    /** 扣额度：只有走到远程或本地作答的请求才调用。 */
    public Result consume(String channel, String sessionId) {
        return evaluate(channel, sessionId, Mode.CONSUME);
    }

    /**
     * 只读探测：状态接口用。
     *
     * <p>前端加载页面就会调一次状态，如果这里也计数，用户什么都没问额度就少一格。
     * 所以 inspect 只判"能不能显示入口、现在是不是服务时段、额度还剩多少"，不写计数器。</p>
     */
    public Result inspect(String channel) {
        return evaluate(channel, null, Mode.INSPECT);
    }

    /** 当前额度存储名，状态接口展示用。 */
    public String quotaStoreName() {
        return quotaStore.name();
    }

    private Result evaluate(String channel, String sessionId, Mode mode) {
        long tenantId = tenantId();
        String key = channel == null || channel.isBlank()
                ? CsFence.WEB_WIDGET : channel.trim().toUpperCase();
        CsFence fence = fenceService.get(tenantId, key);

        if (!fence.enabled()) {
            return Result.deny(REASON_CHANNEL_OFF, fence.fenceReply(), fence, key);
        }

        CsSubject subject = currentSubject();
        if (fence.requireLogin() && subject == null) {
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

        if (mode == Mode.ADMIT) {
            return Result.allow(fence, key, -1);
        }

        // 走到这里 subject 一定不为 null：requireLogin=false 且未登录时用匿名 USER:0，
        // 对外 OpenAPI 由控制器先校验凭据并设置主体
        CsSubject effective = subject == null ? CsSubject.user(0L) : subject;
        String subjectKey = tenantId + ":" + effective.key();
        int limitPerDay = fence.userPerDay();
        int used = limitPerDay > 0 ? quotaStore.usedToday(tenantId, effective) : 0;

        int limitPerMinute = fence.userPerMinute();
        if (limitPerMinute > 0) {
            boolean over = mode == Mode.CONSUME
                    ? !acquireMinute(subjectKey, limitPerMinute)
                    : minuteWindowFull(subjectKey, limitPerMinute);
            if (over) {
                // 被分钟限额挡住时当前这次没扣日额度，剩余次数要如实报给前端
                int left = limitPerDay > 0 ? Math.max(0, limitPerDay - used) : -1;
                return Result.deny(REASON_USER_RATE,
                        "问得有点快，先歇一分钟。这期间常见问题我仍然可以直接答。", fence, key, left);
            }
        }

        int maxRounds = fence.maxRounds();
        if (mode == Mode.CONSUME && maxRounds > 0 && sessionId != null && !sessionId.isBlank()
                && sessionRounds.getOrDefault(tenantId + ":" + sessionId, 0) >= maxRounds) {
            int left = limitPerDay > 0 ? Math.max(0, limitPerDay - used) : -1;
            return Result.deny(REASON_SESSION_ROUNDS,
                    "这轮对话已经够长了，开个新会话继续问吧。", fence, key, left);
        }

        if (mode == Mode.CONSUME && limitPerDay > 0) {
            if (!quotaStore.tryConsume(tenantId, effective, limitPerDay)) {
                return Result.deny(REASON_USER_DAILY, "今天的提问次数用完了，明天再来。急事可以走「意见反馈」。",
                        fence, key, 0);
            }
            used++;
        }

        if (mode == Mode.CONSUME && maxRounds > 0 && sessionId != null && !sessionId.isBlank()) {
            if (sessionRounds.size() > 5000) {
                // 会话 id 由前端生成，不清理会随浏览器数量无限长；这里只做粗粒度兜底
                sessionRounds.clear();
            }
            sessionRounds.merge(tenantId + ":" + sessionId, 1, Integer::sum);
        }

        int remaining = limitPerDay > 0 ? Math.max(0, limitPerDay - used) : -1;
        return Result.allow(fence, key, remaining);
    }

    /** 配置变更或测试用：清空所有计数。 */
    public void clearCounters() {
        minuteWindows.clear();
        sessionRounds.clear();
        quotaStore.clear();
    }

    // ==================== 内部 ====================

    /**
     * 当前主体：对外凭据优先（控制器校验后放在 ThreadLocal），其次登录用户。
     *
     * <p>没有登录用户时返回 null，由围栏的 requireLogin 决定放不放行；
     * requireLogin=false 的匿名访问在计数处落到 USER:0。</p>
     */
    private static CsSubject currentSubject() {
        CsSubject external = CsSubjectContext.get();
        if (external != null) {
            return external;
        }
        Long userId = TenantContext.getUserId();
        return userId == null ? null : CsSubject.user(userId);
    }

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
