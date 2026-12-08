package com.liteerp.faq;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.liteerp.common.context.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 租户自定义话术的维护。
 *
 * <p>只做增删改查这一层，匹配逻辑在 {@link FaqLocalPhraseService}：那边负责"命中哪条"，
 * 这边负责"有哪些"。分开的好处是匹配逻辑可以单测，不用担心数据库。</p>
 *
 * <p>每次写操作都会清掉话术缓存，保存后下一次提问立即生效。</p>
 */
@Service
public class FaqPhraseService {

    /** 话术视图。channelScope 为空表示全通道，否则是 CsFence.CHANNELS 里的通道编码。 */
    public record PhraseView(Long id, String title, String keywords, String answer, String category,
                             String channelScope, Integer sortNo, Boolean enabled) {}

    /** 保存请求；id 为空表示新增。 */
    public record PhraseCommand(Long id, String title, String keywords, String answer, String category,
                                String channelScope, Integer sortNo, Boolean enabled) {}

    private final JdbcTemplate jdbcTemplate;
    private final FaqLocalPhraseService phraseService;

    public FaqPhraseService(JdbcTemplate jdbcTemplate, FaqLocalPhraseService phraseService) {
        this.jdbcTemplate = jdbcTemplate;
        this.phraseService = phraseService;
    }

    public List<PhraseView> list() {
        long tenantId = tenantId();
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT id, title, keywords, answer, category, channel_scope, sort_no, enabled
                FROM sys_faq_phrase
                WHERE tenant_id = ? AND deleted = 0
                ORDER BY sort_no, id
                """, tenantId);
        List<PhraseView> result = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            result.add(new PhraseView(
                    asLong(row.get("id")),
                    asString(row.get("title")),
                    asString(row.get("keywords")),
                    asString(row.get("answer")),
                    asString(row.get("category")),
                    asString(row.get("channel_scope")),
                    asInt(row.get("sort_no"), 0),
                    asInt(row.get("enabled"), 1) != 0));
        }
        return result;
    }

    @Transactional(rollbackFor = Exception.class)
    public void save(PhraseCommand command, Long userId) {
        long tenantId = tenantId();
        LocalDateTime now = LocalDateTime.now();
        int sortNo = command.sortNo() == null ? 0 : command.sortNo();
        boolean enabled = command.enabled() == null || command.enabled();
        String category = trimToEmpty(command.category());
        String channelScope = normalizeChannelScope(command.channelScope());
        if (command.id() == null) {
            jdbcTemplate.update("""
                    INSERT INTO sys_faq_phrase (id, tenant_id, title, keywords, answer, category, channel_scope,
                        sort_no, enabled, created_at, updated_at, created_by, updated_by, deleted)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
                    """,
                    IdWorker.getId(), tenantId, command.title().trim(), command.keywords().trim(),
                    command.answer().trim(), category, channelScope, sortNo, enabled ? 1 : 0,
                    Timestamp.valueOf(now), Timestamp.valueOf(now), userId, userId);
        } else {
            jdbcTemplate.update("""
                    UPDATE sys_faq_phrase SET title = ?, keywords = ?, answer = ?, category = ?, channel_scope = ?,
                        sort_no = ?, enabled = ?, updated_at = ?, updated_by = ?
                    WHERE id = ? AND tenant_id = ? AND deleted = 0
                    """,
                    command.title().trim(), command.keywords().trim(), command.answer().trim(), category,
                    channelScope, sortNo, enabled ? 1 : 0, Timestamp.valueOf(now), userId, command.id(), tenantId);
        }
        phraseService.evict(tenantId);
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id, Long userId) {
        long tenantId = tenantId();
        jdbcTemplate.update("""
                UPDATE sys_faq_phrase SET deleted = 1, updated_at = ?, updated_by = ?
                WHERE id = ? AND tenant_id = ? AND deleted = 0
                """, Timestamp.valueOf(LocalDateTime.now()), userId, id, tenantId);
        phraseService.evict(tenantId);
    }

    private static long tenantId() {
        Long tenantId = TenantContext.getTenantId();
        return tenantId == null ? 0L : tenantId;
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    /** 通道范围只接受已知通道或空（全通道），避免写入拼错的编码后静默永不命中。 */
    private static String normalizeChannelScope(String value) {
        String scope = trimToEmpty(value).toUpperCase();
        if (scope.isEmpty()) {
            return "";
        }
        if (!CsFence.CHANNELS.contains(scope)) {
            throw com.liteerp.common.exception.BizException.of(
                    com.liteerp.common.exception.ErrorCode.PARAM_ERROR,
                    "未知通道：" + value + "，可选 " + String.join("/", CsFence.CHANNELS) + "，留空表示全通道");
        }
        return scope;
    }

    private static Long asLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        return value == null ? null : Long.parseLong(String.valueOf(value));
    }

    private static String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static int asInt(Object value, int fallback) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        return value == null ? fallback : Integer.parseInt(String.valueOf(value));
    }
}
