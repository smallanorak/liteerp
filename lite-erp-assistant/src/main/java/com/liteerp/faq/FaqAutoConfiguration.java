package com.liteerp.faq;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * FAQ 接入装配。
 *
 * <p>和以前最大的区别：这里不再按 {@code liteerp.faq.enabled} 决定要不要注册 Bean。
 * 接入开关已经搬到数据库（{@code sys_faq_config.enabled}），Bean 常驻，运行期由
 * {@link FaqConfigService} 决定走远程、走本地还是降级。这样做的好处是"关掉助手"不用重启：
 * 管理员在页面上关一下，下一个请求就生效。</p>
 *
 * <p>{@link FaqGuard} 与问答接口同生共死：接口在，护栏就在，不允许出现"开了问答没开护栏"的状态。</p>
 */
@Configuration
@EnableConfigurationProperties({FaqProperties.class, FaqGuardProperties.class})
public class FaqAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(FaqAutoConfiguration.class);

    @Bean
    public FaqClient faqClient(ObjectMapper objectMapper) {
        return new FaqClient(objectMapper);
    }

    @Bean
    public FaqGuard faqGuard(FaqGuardProperties properties, CsSensitiveWordService sensitiveWords) {
        // 词表 = 内置词（properties）+ 租户自定义词（数据库）；这里把数据库那一层接进来
        return new FaqGuard(properties, sensitiveWords);
    }

    /**
     * 日额度存储：默认内存，单实例够用。
     *
     * <p>多实例部署时配 {@code liteerp.cs.quota.store=jdbc}，各实例共用
     * {@code sys_cs_quota_day}。选 jdbc 但容器里没有 JdbcTemplate（比如裁剪过依赖的
     * 集成测试），退回内存并打 WARN，不因为一个可选存储把启动打挂。</p>
     */
    @Bean
    public CsQuotaStore csQuotaStore(ObjectProvider<JdbcTemplate> jdbcTemplate,
                                     @Value("${liteerp.cs.quota.store:memory}") String store) {
        if ("jdbc".equalsIgnoreCase(store == null ? "" : store.trim())) {
            JdbcTemplate template = jdbcTemplate.getIfAvailable();
            if (template != null) {
                log.info("智能客服日额度存储：jdbc（多实例共享）");
                return new JdbcCsQuotaStore(template);
            }
            log.warn("liteerp.cs.quota.store=jdbc 但当前上下文没有 JdbcTemplate，退回内存计数");
        }
        return new MemoryCsQuotaStore();
    }

    /**
     * AppSecret 落库加密器。
     *
     * <p>根密钥优先取 {@code liteerp.faq.secret-key}（环境变量 LITEERP_FAQ_SECRET_KEY，
     * 64 位十六进制），没配就按 JWT secret 派生——老环境升级时不用先加一个新变量，
     * 但一旦开始写密文就必须固定下来，否则重启后解不开。</p>
     */
    @Bean
    public FaqSecretCipher faqSecretCipher(FaqProperties properties,
                                           @Value("${liteerp.jwt.secret:}") String jwtSecret) {
        return new FaqSecretCipher(properties.secretKey(), jwtSecret);
    }

    /**
     * 启动自检：把"问答为什么不通"提前到启动日志里说清楚。
     *
     * <p>兜底配置仍指向 {@code localhost:8080} 时，说明这套环境还没有任何可用凭据
     * （库里的 {@code sys_faq_config} 与环境变量都空）——此时问答只会走本地话术或降级回复。
     * 这条 WARN 不影响启动，但省掉一次"点了没反应，去翻三个配置文件"的排查。</p>
     */
    @Bean
    public ApplicationRunner faqStartupCheck(FaqProperties properties) {
        return args -> {
            if (!properties.enabled()) {
                log.info("智能助手：内置兜底已关闭，运行时以数据库配置 sys_faq_config 为准");
                return;
            }
            String baseUrl = properties.baseUrl();
            if (baseUrl == null || baseUrl.isBlank() || baseUrl.contains("localhost")
                    || baseUrl.contains("127.0.0.1")) {
                log.warn("智能助手兜底地址仍指向本机（liteerp.faq.base-url={}）："
                        + "若库里与环境变量都没有凭据，问答将走本地话术或降级回复", baseUrl);
            } else if (!properties.hasCredential()) {
                log.warn("智能助手已配置地址 {} 但缺少 appId/appSecret，问答将无法发起远程请求", baseUrl);
            }
        };
    }
}
