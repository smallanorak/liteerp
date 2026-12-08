package com.liteerp.faq;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.liteerp.common.context.TenantContext;
import com.liteerp.common.exception.BizException;
import com.liteerp.common.exception.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 通道围栏的读取与保存。
 *
 * <p>读取走"每租户一份快照 + 写后清掉"，和接入配置同一个套路：问答是高频路径，
 * 围栏判定每次查库没必要；配置是低频人工操作，清缓存足够。</p>
 *
 * <p>默认行在这里惰性创建，而不是写进 Flyway：迁移里给每个租户造 ID 很别扭，
 * 而且以后开通新租户还得再改一次迁移。第一次读或第一次提问时补三个通道，
 * 老租户升级、新租户开通走同一段代码。</p>
 */
@Service
public class CsFenceService {

    private static final Logger log = LoggerFactory.getLogger(CsFenceService.class);

    private final JdbcTemplate jdbcTemplate;
    private final Map<Long, Map<String, CsFence>> cache = new ConcurrentHashMap<>();

    public CsFenceService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** 当前租户全部通道，按固定顺序返回，前端表格不用再排序。 */
    public List<CsFence> list() {
        long tenantId = tenantId();
        Map<String, CsFence> fences = snapshot(tenantId);
        List<CsFence> result = new ArrayList<>(CsFence.CHANNELS.size());
        for (String channel : CsFence.CHANNELS) {
            CsFence fence = fences.get(channel);
            result.add(fence == null ? CsFence.defaults(channel) : fence);
        }
        return result;
    }

    /** 取单通道围栏；库里没有就返回该通道的出厂值。 */
    public CsFence get(long tenantId, String channel) {
        String key = channel == null ? CsFence.WEB_WIDGET : channel.trim().toUpperCase();
        CsFence fence = snapshot(tenantId).get(key);
        return fence == null ? CsFence.defaults(key) : fence;
    }

    @Transactional(rollbackFor = Exception.class)
    public void save(CsFence fence, Long userId) {
        if (!CsFence.CHANNELS.contains(fence.channel())) {
            throw BizException.of(ErrorCode.PARAM_ERROR, "未知通道：" + fence.channel());
        }
        long tenantId = tenantId();
        ensureDefaults(tenantId, userId);
        LocalDateTime now = LocalDateTime.now();
        jdbcTemplate.update("""
                UPDATE sys_cs_channel_fence SET enabled = ?, require_login = ?, allowed_roles = ?,
                    service_from = ?, service_to = ?, user_per_minute = ?, user_per_day = ?, max_rounds = ?,
                    allow_remote = ?, allow_stream = ?, allow_feedback = ?, fence_reply = ?,
                    updated_at = ?, updated_by = ?
                WHERE tenant_id = ? AND channel = ? AND deleted = 0
                """,
                fence.enabled() ? 1 : 0, fence.requireLogin() ? 1 : 0, fence.allowedRoles(),
                fence.serviceFrom(), fence.serviceTo(), fence.userPerMinute(), fence.userPerDay(),
                fence.maxRounds(), fence.allowRemote() ? 1 : 0, fence.allowStream() ? 1 : 0,
                fence.allowFeedback() ? 1 : 0, fence.fenceReply(), Timestamp.valueOf(now), userId,
                tenantId, fence.channel());
        cache.remove(tenantId);
        log.info("[cs] 通道围栏已更新 tenant={} channel={} enabled={} by user={}",
                tenantId, fence.channel(), fence.enabled(), userId);
    }

    /** 配置变更后清缓存。 */
    public void evict(Long tenantId) {
        if (tenantId != null) {
            cache.remove(tenantId);
        }
    }

    // ==================== 内部 ====================

    private Map<String, CsFence> snapshot(long tenantId) {
        Map<String, CsFence> cached = cache.get(tenantId);
        if (cached != null) {
            return cached;
        }
        // 不放在 computeIfAbsent 里：里面要写库，持锁做 I/O 容易把并发读拖住
        ensureDefaults(tenantId, null);
        Map<String, CsFence> loaded = load(tenantId);
        cache.put(tenantId, loaded);
        return loaded;
    }

    private Map<String, CsFence> load(long tenantId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT channel, enabled, require_login, allowed_roles, service_from, service_to,
                       user_per_minute, user_per_day, max_rounds, allow_remote, allow_stream,
                       allow_feedback, fence_reply
                FROM sys_cs_channel_fence
                WHERE tenant_id = ? AND deleted = 0
                """, tenantId);
        Map<String, CsFence> fences = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            String channel = asString(row.get("channel"));
            fences.put(channel, new CsFence(
                    channel,
                    asBoolean(row.get("enabled")),
                    asBoolean(row.get("require_login")),
                    asString(row.get("allowed_roles")),
                    asString(row.get("service_from")),
                    asString(row.get("service_to")),
                    asInt(row.get("user_per_minute"), 20),
                    asInt(row.get("user_per_day"), 300),
                    asInt(row.get("max_rounds"), 0),
                    asBoolean(row.get("allow_remote")),
                    asBoolean(row.get("allow_stream")),
                    asBoolean(row.get("allow_feedback")),
                    asString(row.get("fence_reply"))));
        }
        return fences;
    }

    /** 补齐本租户缺少的通道行；已经是满的就直接返回。 */
    private void ensureDefaults(long tenantId, Long userId) {
        List<String> existing = jdbcTemplate.queryForList("""
                SELECT channel FROM sys_cs_channel_fence WHERE tenant_id = ? AND deleted = 0
                """, String.class, tenantId);
        LocalDateTime now = LocalDateTime.now();
        for (String channel : CsFence.CHANNELS) {
            if (existing.contains(channel)) {
                continue;
            }
            CsFence fence = CsFence.defaults(channel);
            try {
                jdbcTemplate.update("""
                        INSERT INTO sys_cs_channel_fence (id, tenant_id, channel, enabled, require_login,
                            allowed_roles, service_from, service_to, user_per_minute, user_per_day, max_rounds,
                            allow_remote, allow_stream, allow_feedback, fence_reply, created_at, updated_at,
                            created_by, updated_by, deleted)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
                        """,
                        IdWorker.getId(), tenantId, fence.channel(),
                        fence.enabled() ? 1 : 0, fence.requireLogin() ? 1 : 0, fence.allowedRoles(),
                        fence.serviceFrom(), fence.serviceTo(), fence.userPerMinute(), fence.userPerDay(),
                        fence.maxRounds(), fence.allowRemote() ? 1 : 0, fence.allowStream() ? 1 : 0,
                        fence.allowFeedback() ? 1 : 0, fence.fenceReply(),
                        Timestamp.valueOf(now), Timestamp.valueOf(now), userId, userId);
                log.info("[cs] 补齐通道围栏 tenant={} channel={}", tenantId, channel);
            } catch (DuplicateKeyException ex) {
                // 两个请求同时首次访问同一租户：唯一索引挡住重复，这一行当已存在即可
                log.debug("[cs] 通道围栏已由并发请求补齐 tenant={} channel={}", tenantId, channel);
            }
        }
    }

    private static long tenantId() {
        Long tenantId = TenantContext.getTenantId();
        return tenantId == null ? 0L : tenantId;
    }

    private static boolean asBoolean(Object value) {
        if (value == null) {
            return false;
        }
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value instanceof Number number) {
            return number.intValue() != 0;
        }
        return Boolean.parseBoolean(String.valueOf(value));
    }

    private static int asInt(Object value, int fallback) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}
