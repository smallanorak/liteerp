package com.liteerp.faq;

import java.time.LocalDateTime;

/**
 * 对外接入凭据的视图（不含明文与哈希）。
 *
 * @param keyPrefix 明文前 11 位，够运营辨认是哪一把，泄露不了完整密钥
 */
public record CsOpenApiClient(long id, long tenantId, String name, String keyPrefix, boolean enabled,
                              LocalDateTime expiresAt, LocalDateTime lastUsedAt, LocalDateTime createdAt) {
}
