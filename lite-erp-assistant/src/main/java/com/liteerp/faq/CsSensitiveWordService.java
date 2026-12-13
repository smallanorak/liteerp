package com.liteerp.faq;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.liteerp.common.context.TenantContext;
import com.liteerp.common.exception.BizException;
import com.liteerp.common.exception.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 租户自定义敏感词：维护 + 匹配。
 *
 * <p>内置词仍在 {@link FaqGuardProperties} 里，这里只存"租户额外加的"和"要豁免的"。
 * 这样升级不会把上千条内置词灌进每个租户，也不会因为迁移覆盖掉运营改过的词。</p>
 *
 * <p>动作四种，职责单一：</p>
 * <ul>
 *   <li>{@code BLOCK}：命中即拒答，用词条话术或类别默认话术；</li>
 *   <li>{@code ALLOW}：显式豁免，命中后连内置词都不再判——用于"某个表述在本租户是正常业务"；</li>
 *   <li>{@code WARN}：只记指标不拦人，先观察一段时间再决定要不要 BLOCK；</li>
 *   <li>{@code MASK}：只作用于输出侧，命中片段替换为 {@code ***}，不拒答。</li>
 * </ul>
 * MASK 与 BLOCK 同时命中时 BLOCK 优先；ALLOW 命中则整体跳过（含脱敏）。
 */
@Service
public class CsSensitiveWordService implements WordChecker {

    private static final Logger log = LoggerFactory.getLogger(CsSensitiveWordService.class);

    private final JdbcTemplate jdbcTemplate;
    private final Map<Long, List<CsSensitiveWord>> cache = new ConcurrentHashMap<>();

    public CsSensitiveWordService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    // ==================== 匹配 ====================

    @Override
    public Hit check(String normalizedText, String channel, Scope scope) {
        if (normalizedText == null || normalizedText.isBlank()) {
            return null;
        }
        return hitIn(snapshot(tenantId()), normalizedText, channel, scope);
    }

    @Override
    public List<Hit> maskHits(String normalizedText, String channel) {
        if (normalizedText == null || normalizedText.isBlank()) {
            return List.of();
        }
        return maskIn(snapshot(tenantId()), normalizedText, channel);
    }

    @Override
    public boolean hasMask(String channel) {
        for (CsSensitiveWord entry : snapshot(tenantId())) {
            if (entry.enabled() && CsSensitiveWord.ACT_MASK.equals(entry.action())
                    && entry.appliesTo(Scope.OUTPUT) && entry.appliesToChannel(channel)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public int maxMaskLength(String channel) {
        int max = 0;
        for (CsSensitiveWord entry : snapshot(tenantId())) {
            if (entry.enabled() && CsSensitiveWord.ACT_MASK.equals(entry.action())
                    && entry.appliesTo(Scope.OUTPUT) && entry.appliesToChannel(channel)
                    && entry.word() != null) {
                max = Math.max(max, entry.word().length());
            }
        }
        return max;
    }

    /**
     * 输出侧脱敏命中：返回全部 MASK 词，按词长倒序。
     *
     * <p>必须全量而不是只取一条：一段答案可能同时出现"内部价"和"成本价"，只换一个等于没做。</p>
     */
    static List<Hit> maskIn(List<CsSensitiveWord> words, String normalizedText, String channel) {
        if (words == null || words.isEmpty() || normalizedText == null || normalizedText.isBlank()) {
            return List.of();
        }
        List<Hit> hits = new ArrayList<>();
        for (CsSensitiveWord entry : words) {
            if (!entry.enabled() || !CsSensitiveWord.ACT_MASK.equals(entry.action())
                    || !entry.appliesTo(Scope.OUTPUT) || !entry.appliesToChannel(channel)) {
                continue;
            }
            String word = entry.word();
            if (word != null && !word.isEmpty() && normalizedText.contains(word)) {
                hits.add(new Hit(word, entry.category(), entry.action(), entry.effectiveReply()));
            }
        }
        hits.sort((a, b) -> Integer.compare(b.word().length(), a.word().length()));
        return hits;
    }

    /**
     * 纯函数匹配：供运行期与单测共用。
     *
     * <p>优先级是 ALLOW &gt; BLOCK &gt; WARN：ALLOW 是"运营明确说这个词在本租户没问题"，
     * 一旦命中就整体豁免，否则豁免功能等于没有。</p>
     */
    static Hit hitIn(List<CsSensitiveWord> words, String normalizedText, String channel, Scope scope) {
        if (words == null || words.isEmpty() || normalizedText == null || normalizedText.isBlank()) {
            return null;
        }
        Hit allow = null;
        Hit block = null;
        Hit warn = null;
        for (CsSensitiveWord entry : words) {
            if (!entry.enabled() || !entry.appliesTo(scope) || !entry.appliesToChannel(channel)) {
                continue;
            }
            String word = entry.word();
            if (word == null || word.isEmpty() || !normalizedText.contains(word)) {
                continue;
            }
            Hit hit = new Hit(word, entry.category(), entry.action(), entry.effectiveReply());
            if (hit.exempt()) {
                allow = allow == null ? hit : allow;
            } else if (hit.blocked()) {
                block = block == null ? hit : block;
            } else {
                warn = warn == null ? hit : warn;
            }
        }
        if (allow != null) {
            return allow;
        }
        return block != null ? block : warn;
    }

    /**
     * 全量命中：检测接口用，运营要看到"这段话到底踩了哪几个词"，而不是只看到最强的那条。
     *
     * <p>顺序仍是 ALLOW → BLOCK → WARN，和运行期口径一致；同一词条只出一次。</p>
     */
    static List<Hit> hitsIn(List<CsSensitiveWord> words, String normalizedText, String channel, Scope scope) {
        List<Hit> allowed = new ArrayList<>();
        List<Hit> blocked = new ArrayList<>();
        List<Hit> warned = new ArrayList<>();
        if (words == null || words.isEmpty() || normalizedText == null || normalizedText.isBlank()) {
            return List.of();
        }
        for (CsSensitiveWord entry : words) {
            if (!entry.enabled() || !entry.appliesTo(scope) || !entry.appliesToChannel(channel)) {
                continue;
            }
            String word = entry.word();
            if (word == null || word.isEmpty() || !normalizedText.contains(word)) {
                continue;
            }
            Hit hit = new Hit(word, entry.category(), entry.action(), entry.effectiveReply());
            if (hit.exempt()) {
                allowed.add(hit);
            } else if (hit.blocked()) {
                blocked.add(hit);
            } else {
                warned.add(hit);
            }
        }
        List<Hit> all = new ArrayList<>(allowed.size() + blocked.size() + warned.size());
        all.addAll(allowed);
        all.addAll(blocked);
        all.addAll(warned);
        return all;
    }

    /** 全量命中，供管理端检测用。 */
    public List<Hit> checkAll(String text, String channel, Scope scope) {
        return hitsIn(snapshot(tenantId()), text, channel, scope);
    }

    // ==================== 维护 ====================

    public List<CsSensitiveWord> list() {
        return new ArrayList<>(snapshot(tenantId()));
    }

    @Transactional(rollbackFor = Exception.class)
    public void save(WordCommand command, Long userId) {
        long tenantId = tenantId();
        String display = command.word() == null ? null : command.word().trim();
        String normalized = display == null ? "" : FaqGuard.normalize(display);
        if (normalized.isEmpty()) {
            throw BizException.of(ErrorCode.PARAM_ERROR, "词条不能为空（去掉空白和符号后至少一个字）");
        }
        if (normalized.length() > 64) {
            throw BizException.of(ErrorCode.PARAM_ERROR, "词条超过 64 字，请拆成多条");
        }
        String category = normalizeCategory(command.category());
        String action = normalizeAction(command.action());
        String scope = normalizeScope(command.scope());
        String channelScope = normalizeChannelScope(command.channelScope());
        Long id = command.id();

        // 查重必须排除"正在编辑的这一行"：否则打开编辑框什么都不改直接保存也会报"已存在"
        List<Map<String, Object>> existing = jdbcTemplate.queryForList("""
                SELECT id, word FROM sys_cs_sensitive_word
                WHERE tenant_id = ? AND channel_scope = ? AND deleted = 0
                """, tenantId, channelScope);
        for (Map<String, Object> row : existing) {
            Long rowId = asLong(row.get("id"));
            if (id != null && id.equals(rowId)) {
                continue;
            }
            if (normalized.equals(asString(row.get("word")))) {
                throw BizException.of(ErrorCode.PARAM_ERROR, "该词条已存在：" + display);
            }
        }

        LocalDateTime now = LocalDateTime.now();
        if (id == null) {
            // 唯一索引 (tenant_id, word, channel_scope) 不管 deleted，删掉的词如果直接 INSERT 会撞索引，
            // 用户看到的是"编码已存在"这种对不上号的话。同词同渠道有墓碑行时把它复活，id 保持不变。
            List<Map<String, Object>> tombstone = jdbcTemplate.queryForList("""
                    SELECT id FROM sys_cs_sensitive_word
                    WHERE tenant_id = ? AND word = ? AND channel_scope = ? AND deleted = 1
                    """, tenantId, normalized, channelScope);
            if (!tombstone.isEmpty()) {
                jdbcTemplate.update("""
                        UPDATE sys_cs_sensitive_word SET display_word = ?, category = ?, action = ?, scope = ?,
                            reply = ?, enabled = ?, source = 'TENANT', updated_at = ?, updated_by = ?, deleted = 0
                        WHERE id = ? AND tenant_id = ?
                        """,
                        display, category, action, scope, blankToNull(command.reply()),
                        command.enabled() ? 1 : 0, Timestamp.valueOf(now), userId,
                        asLong(tombstone.get(0).get("id")), tenantId);
                cache.remove(tenantId);
                log.info("[cs] 敏感词已恢复 tenant={} word={} by user={}", tenantId, display, userId);
                return;
            }
            jdbcTemplate.update("""
                    INSERT INTO sys_cs_sensitive_word (id, tenant_id, word, display_word, category, action,
                        scope, channel_scope, reply, source, enabled, created_at, updated_at,
                        created_by, updated_by, deleted)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'TENANT', ?, ?, ?, ?, ?, 0)
                    """,
                    IdWorker.getId(), tenantId, normalized, display, category, action, scope,
                    channelScope, blankToNull(command.reply()), command.enabled() ? 1 : 0,
                    Timestamp.valueOf(now), Timestamp.valueOf(now), userId, userId);
        } else {
            jdbcTemplate.update("""
                    UPDATE sys_cs_sensitive_word SET word = ?, display_word = ?, category = ?, action = ?,
                        scope = ?, channel_scope = ?, reply = ?, enabled = ?, updated_at = ?, updated_by = ?
                    WHERE id = ? AND tenant_id = ? AND deleted = 0
                    """,
                    normalized, display, category, action, scope, channelScope,
                    blankToNull(command.reply()), command.enabled() ? 1 : 0,
                    Timestamp.valueOf(now), userId, id, tenantId);
        }
        cache.remove(tenantId);
        log.info("[cs] 敏感词已保存 tenant={} category={} action={} by user={}",
                tenantId, category, action, userId);
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id, Long userId) {
        long tenantId = tenantId();
        jdbcTemplate.update("""
                UPDATE sys_cs_sensitive_word SET deleted = 1, updated_at = ?, updated_by = ?
                WHERE id = ? AND tenant_id = ? AND deleted = 0
                """, Timestamp.valueOf(LocalDateTime.now()), userId, id, tenantId);
        cache.remove(tenantId);
    }

    public void evict(Long tenantId) {
        if (tenantId != null) {
            cache.remove(tenantId);
        }
    }

    // ==================== 内部 ====================

    private List<CsSensitiveWord> snapshot(long tenantId) {
        List<CsSensitiveWord> cached = cache.get(tenantId);
        if (cached != null) {
            return cached;
        }
        List<CsSensitiveWord> loaded = load(tenantId);
        cache.put(tenantId, loaded);
        return loaded;
    }

    private List<CsSensitiveWord> load(long tenantId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT id, word, display_word, category, action, scope, channel_scope, reply, enabled, source
                FROM sys_cs_sensitive_word
                WHERE tenant_id = ? AND deleted = 0
                ORDER BY id
                """, tenantId);
        List<CsSensitiveWord> words = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            words.add(new CsSensitiveWord(
                    asLong(row.get("id")),
                    asString(row.get("word")),
                    asString(row.get("display_word")),
                    asString(row.get("category")),
                    asString(row.get("action")),
                    asString(row.get("scope")),
                    asString(row.get("channel_scope")),
                    asString(row.get("reply")),
                    asInt(row.get("enabled"), 1) != 0,
                    asString(row.get("source"))));
        }
        return words;
    }

    private static String normalizeCategory(String category) {
        String value = category == null ? CsSensitiveWord.CAT_SENSITIVE : category.trim().toUpperCase();
        for (String allowed : List.of(CsSensitiveWord.CAT_SENSITIVE, CsSensitiveWord.CAT_OFF_TOPIC,
                CsSensitiveWord.CAT_AD, CsSensitiveWord.CAT_PRIVACY)) {
            if (allowed.equals(value)) {
                return value;
            }
        }
        throw BizException.of(ErrorCode.PARAM_ERROR, "未知类别：" + category);
    }

    private static String normalizeAction(String action) {
        String value = action == null ? CsSensitiveWord.ACT_BLOCK : action.trim().toUpperCase();
        for (String allowed : List.of(CsSensitiveWord.ACT_BLOCK, CsSensitiveWord.ACT_WARN,
                CsSensitiveWord.ACT_ALLOW, CsSensitiveWord.ACT_MASK)) {
            if (allowed.equals(value)) {
                return value;
            }
        }
        throw BizException.of(ErrorCode.PARAM_ERROR, "动作只支持 BLOCK / WARN / ALLOW / MASK：" + action);
    }

    private static String normalizeScope(String scope) {
        String value = scope == null || scope.isBlank() ? CsSensitiveWord.SCOPE_BOTH : scope.trim().toUpperCase();
        for (String allowed : List.of(CsSensitiveWord.SCOPE_INPUT, CsSensitiveWord.SCOPE_OUTPUT,
                CsSensitiveWord.SCOPE_BOTH)) {
            if (allowed.equals(value)) {
                return value;
            }
        }
        throw BizException.of(ErrorCode.PARAM_ERROR, "作用范围只支持 INPUT / OUTPUT / BOTH：" + scope);
    }

    /** 通道范围支持逗号分隔；只接受已知通道，避免写入拼错的编码后"配了但永远不生效"。 */
    private static String normalizeChannelScope(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        List<String> channels = new ArrayList<>();
        for (String part : raw.split("[,，]")) {
            String value = part.trim().toUpperCase();
            if (value.isEmpty()) {
                continue;
            }
            if (!CsFence.CHANNELS.contains(value)) {
                throw BizException.of(ErrorCode.PARAM_ERROR,
                        "未知通道：" + part + "，可选 " + String.join("/", CsFence.CHANNELS) + "，留空表示全部");
            }
            if (!channels.contains(value)) {
                channels.add(value);
            }
        }
        return String.join(",", channels);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static long tenantId() {
        Long tenantId = TenantContext.getTenantId();
        return tenantId == null ? 0L : tenantId;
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
        if (value == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    /**
     * 新增或修改词条。
     *
     * @param id           为空表示新增
     * @param word         原词，服务端负责归一化
     * @param category     SENSITIVE / OFF_TOPIC / AD / PRIVACY
     * @param action       BLOCK / WARN / ALLOW / MASK
     * @param scope        INPUT / OUTPUT / BOTH
     * @param channelScope 逗号分隔通道，空表示全部
     * @param reply        命中话术，空则用类别默认；MASK 不使用
     * @param enabled      是否启用
     */
    public record WordCommand(Long id, String word, String category, String action, String scope,
                              String channelScope, String reply, boolean enabled) {
    }
}
