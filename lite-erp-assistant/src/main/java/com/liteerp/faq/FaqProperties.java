package com.liteerp.faq;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * LiteERP 接入 FAQ Platform 的启动期配置。
 *
 * <p>接入凭据由运维在服务端下发：要么落在 {@code sys_faq_config}（库里有行就优先用它），
 * 要么用这里的 {@code liteerp.faq.*} 环境变量兜底。ERP 后台不提供「接入配置」页面，
 * 智能客服页只维护常用对话与敏感词。这里的配置有两个用途：</p>
 * <ol>
 *   <li>数据库还没有配置行时的兜底（全新部署、老环境升级都靠它先把助手跑起来）；</li>
 *   <li>加密 AppSecret 的根密钥 {@code secret-key}，这个必须走环境变量，不能落库。</li>
 * </ol>
 *
 * @param enabled        兜底开关，仅在数据库无配置行时生效
 * @param baseUrl        兜底 FAQ Platform 地址
 * @param appId          兜底接入标识
 * @param appSecret      兜底签名密钥
 * @param title          兜底助手标题
 * @param greeting       兜底欢迎语
 * @param timeoutMs      兜底超时（毫秒）
 * @param maxAttempts    兜底重试次数
 * @param secretKey      AppSecret 落库加密密钥：64 位十六进制或 32 字节 Base64；
 *                       留空则从 JWT secret 派生，升级后必须固定，否则旧密文解不开
 */
@ConfigurationProperties(prefix = "liteerp.faq")
public record FaqProperties(
        boolean enabled,
        String baseUrl,
        String appId,
        String appSecret,
        String title,
        String greeting,
        int timeoutMs,
        int maxAttempts,
        String secretKey) {

    public FaqProperties {
        baseUrl = (baseUrl == null || baseUrl.isBlank()) ? "" : baseUrl.trim();
        title = (title == null || title.isBlank()) ? FaqConfig.DEFAULT_TITLE : title;
        greeting = (greeting == null || greeting.isBlank()) ? FaqConfig.DEFAULT_GREETING : greeting;
        timeoutMs = timeoutMs <= 0 ? FaqConfig.DEFAULT_TIMEOUT_MS : timeoutMs;
        maxAttempts = maxAttempts <= 0 ? FaqConfig.DEFAULT_MAX_ATTEMPTS : maxAttempts;
    }

    /** 配置里是否具备发起问答的完整凭据（不含开关）。 */
    public boolean hasCredential() {
        return appId != null && !appId.isBlank() && appSecret != null && !appSecret.isBlank();
    }

    /** 兜底配置是否可用。 */
    public boolean configured() {
        return enabled && hasCredential() && baseUrl != null && !baseUrl.isBlank();
    }

    /** 兜底配置转成运行时快照；缺凭据时返回未启用配置。 */
    public FaqConfig toConfig() {
        if (!configured()) {
            return new FaqConfig(false, baseUrl, appId, appSecret, title, greeting, timeoutMs, maxAttempts,
                    FaqConfig.DEFAULT_CACHE_TTL_SECONDS, FaqConfig.DEFAULT_RATE_LIMIT_PER_MINUTE,
                    true, FaqConfig.DEFAULT_DEGRADE_REPLY, FaqConfig.Source.NONE);
        }
        return new FaqConfig(true, baseUrl, appId, appSecret, title, greeting, timeoutMs, maxAttempts,
                FaqConfig.DEFAULT_CACHE_TTL_SECONDS, FaqConfig.DEFAULT_RATE_LIMIT_PER_MINUTE,
                true, FaqConfig.DEFAULT_DEGRADE_REPLY, FaqConfig.Source.YML);
    }
}