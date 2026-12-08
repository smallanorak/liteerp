package com.liteerp.faq;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.liteerp.common.exception.BizException;
import com.liteerp.common.exception.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

/**
 * 对外接入凭据：签发、轮换、吊销与校验。
 *
 * <p>明文只在新建/轮换的响应里出现一次，库里只存 SHA-256。这样即使拿到数据库，
 * 也还原不出能直接用的密钥；前缀单独存一列，是为了让运营在列表里能分辨是哪一把，
 * 而不是把整串显示出来。</p>
 *
 * <p>校验走 {@link JdbcTemplate} 而不是 MyBatis：鉴权发生在 {@code TenantContext}
 * 建立之前，不能让租户拦截器给查询再加一层 tenant_id 条件。</p>
 */
@Service
public class CsOpenApiKeyService {

    private static final Logger log = LoggerFactory.getLogger(CsOpenApiKeyService.class);

    private static final String ALPHABET = "abcdefghijkmnpqrstuvwxyz23456789";
    private static final String PREFIX = "cs_";
    private static final SecureRandom RANDOM = new SecureRandom();

    private static final String COLUMNS =
            "id, tenant_id, name, key_prefix, enabled, expires_at, last_used_at, created_at";

    private static final RowMapper<CsOpenApiClient> MAPPER = (rs, rowNum) -> new CsOpenApiClient(
            rs.getLong("id"),
            rs.getLong("tenant_id"),
            rs.getString("name"),
            rs.getString("key_prefix"),
            rs.getInt("enabled") == 1,
            toLocal(rs.getTimestamp("expires_at")),
            toLocal(rs.getTimestamp("last_used_at")),
            toLocal(rs.getTimestamp("created_at")));

    private final JdbcTemplate jdbcTemplate;

    public CsOpenApiKeyService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<CsOpenApiClient> list(long tenantId) {
        return jdbcTemplate.query(
                "select " + COLUMNS + " from sys_cs_openapi_client"
                        + " where tenant_id = ? and deleted = 0 order by id desc",
                MAPPER, tenantId);
    }

    /** 签发：返回的明文只此一次，前端必须当场提示用户复制走。 */
    public Issued create(long tenantId, String name, LocalDateTime expiresAt, Long operator) {
        String plain = newKey();
        long id = IdWorker.getId();
        jdbcTemplate.update("""
                        insert into sys_cs_openapi_client
                            (id, tenant_id, name, key_prefix, key_hash, enabled, expires_at,
                             last_used_at, created_at, created_by, deleted)
                        values (?, ?, ?, ?, ?, 1, ?, null, ?, ?, 0)
                        """,
                id, tenantId, name, prefixOf(plain), sha256(plain),
                expiresAt == null ? null : Timestamp.valueOf(expiresAt),
                Timestamp.valueOf(LocalDateTime.now()), operator);
        return new Issued(find(tenantId, id), plain);
    }

    /** 轮换：同一把凭据换新密钥，旧密钥立即失效。 */
    public Issued rotate(long tenantId, long id, Long operator) {
        CsOpenApiClient existing = find(tenantId, id);
        if (existing == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "接入凭据不存在或已删除");
        }
        String plain = newKey();
        int rows = jdbcTemplate.update("""
                        update sys_cs_openapi_client
                           set key_prefix = ?, key_hash = ?, last_used_at = null
                         where id = ? and tenant_id = ? and deleted = 0
                        """,
                prefixOf(plain), sha256(plain), id, tenantId);
        if (rows == 0) {
            throw BizException.of(ErrorCode.NOT_FOUND, "接入凭据不存在或已删除");
        }
        log.info("[cs] 轮换对外接入凭据 id={} tenant={} by={}", id, tenantId, operator);
        return new Issued(find(tenantId, id), plain);
    }

    /** 吊销：软删。历史请求日志仍能按 id 对上。 */
    public void delete(long tenantId, long id) {
        int rows = jdbcTemplate.update(
                "update sys_cs_openapi_client set deleted = 1 where id = ? and tenant_id = ? and deleted = 0",
                id, tenantId);
        if (rows == 0) {
            throw BizException.of(ErrorCode.NOT_FOUND, "接入凭据不存在或已删除");
        }
    }

    /**
     * 校验明文密钥。
     *
     * @return 有效返回凭据（含租户），无效/过期/停用返回 null
     */
    public CsOpenApiClient authenticate(String plain) {
        if (plain == null || plain.isBlank() || !plain.startsWith(PREFIX)) {
            return null;
        }
        List<CsOpenApiClient> rows = jdbcTemplate.query(
                "select " + COLUMNS + " from sys_cs_openapi_client"
                        + " where key_hash = ? and enabled = 1 and deleted = 0",
                MAPPER, sha256(plain.trim()));
        if (rows.isEmpty()) {
            return null;
        }
        CsOpenApiClient client = rows.get(0);
        if (client.expiresAt() != null && client.expiresAt().isBefore(LocalDateTime.now())) {
            return null;
        }
        // 最后使用时间失败不影响本次鉴权：这是可观测字段，不是安全边界。
        // 一分钟内重复调用不重复写，避免高频问答把这一行打成热点。
        LocalDateTime now = LocalDateTime.now();
        if (client.lastUsedAt() == null || client.lastUsedAt().isBefore(now.minusMinutes(1))) {
            try {
                jdbcTemplate.update("update sys_cs_openapi_client set last_used_at = ? where id = ?",
                        Timestamp.valueOf(now), client.id());
            } catch (RuntimeException ex) {
                log.debug("[cs] 更新凭据使用时间失败 id={}: {}", client.id(), ex.getMessage());
            }
        }
        return client;
    }

    private CsOpenApiClient find(long tenantId, long id) {
        List<CsOpenApiClient> rows = jdbcTemplate.query(
                "select " + COLUMNS + " from sys_cs_openapi_client"
                        + " where id = ? and tenant_id = ? and deleted = 0",
                MAPPER, id, tenantId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private static String newKey() {
        return PREFIX + random(8) + "_" + random(32);
    }

    private static String random(int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return sb.toString();
    }

    private static String prefixOf(String plain) {
        return plain.substring(0, Math.min(11, plain.length()));
    }

    static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                hex.append(String.format(Locale.ROOT, "%02x", b));
            }
            return hex.toString();
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }

    private static LocalDateTime toLocal(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toLocalDateTime();
    }

    /**
     * 签发结果。
     *
     * @param plainKey 明文，只在这里返回一次，不落库
     */
    public record Issued(CsOpenApiClient client, String plainKey) {
    }
}
