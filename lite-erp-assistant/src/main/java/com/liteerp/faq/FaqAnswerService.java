package com.liteerp.faq;

import com.liteerp.common.context.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 问答决策：先尽量在本地答，实在不行才发远程。
 *
 * <p>处理顺序是固定的，每一步都有明确的理由：</p>
 * <ol>
 *   <li><b>本地话术</b>：命中就直接答，连缓存都不用查——运营写的话术比模型更准，
 *       而且这一类问题的答案本来就不该有随机性。</li>
 *   <li><b>答案缓存</b>：同一问法在 TTL 内只打一次远程。</li>
 *   <li><b>熔断</b>：平台连续失败过就不要再等超时，立即降级。</li>
 *   <li><b>限流</b>：单用户每分钟上限，防止一个人把租户额度刷光。</li>
 *   <li><b>远程</b>：真正需要 RAG / 大模型的问题才走这里。</li>
 * </ol>
 *
 * <p>顺序上"缓存先于限流"是刻意的：缓存命中不消耗额度，用户反复问同一个问题不会被限流卡住。</p>
 */
@Service
public class FaqAnswerService {

    private static final Logger log = LoggerFactory.getLogger(FaqAnswerService.class);

    /** 决策结果：{@code local=true} 时 {@code result} 已是可返回的答案，不必发远程。 */
    public record Decision(boolean local, FaqConfig config, FaqAskResult result, String reason) {}

    private final FaqConfigService configService;
    private final FaqLocalPhraseService phraseService;
    private final FaqAnswerCache answerCache;
    private final FaqRateLimiter rateLimiter;
    private final FaqCircuitBreaker circuitBreaker;
    private final FaqGuard guard;

    public FaqAnswerService(FaqConfigService configService,
                            FaqLocalPhraseService phraseService,
                            FaqAnswerCache answerCache,
                            FaqRateLimiter rateLimiter,
                            FaqCircuitBreaker circuitBreaker,
                            FaqGuard guard) {
        this.configService = configService;
        this.phraseService = phraseService;
        this.answerCache = answerCache;
        this.rateLimiter = rateLimiter;
        this.circuitBreaker = circuitBreaker;
        this.guard = guard;
    }

    /** 输入侧护栏：调用方先过这一关，被拒绝的问题不会进入决策。 */
    public FaqGuard.GuardResult checkInput(String question) {
        return guard.checkQuestion(question);
    }

    /** 输入侧护栏，带通道：租户可以按通道收紧词表。 */
    public FaqGuard.GuardResult checkInput(String question, String channel) {
        return guard.checkQuestion(question, channel);
    }

    /** 输出侧护栏：远程答案落库/返回前的最后一道检查。 */
    public FaqGuard.GuardResult checkOutput(String answer) {
        return guard.checkAnswer(answer);
    }

    /** 输出侧护栏，带通道。 */
    public FaqGuard.GuardResult checkOutput(String answer, String channel) {
        return guard.checkAnswer(answer, channel);
    }

    /** 做一次决策。 */
    public Decision decide(String question) {
        return decide(question, null);
    }

    /** 做一次决策，带通道：按通道生效的本地话术只在该通道命中。 */
    public Decision decide(String question, String channel) {
        long tenantId = tenantId();
        FaqConfig config = configService.effective(tenantId);

        if (config.localPhraseEnabled()) {
            var match = phraseService.match(question, channel);
            if (match.isPresent()) {
                log.debug("[faq] 本地话术命中 tenant={} title={}", tenantId, match.get().title());
                return new Decision(true, config,
                        new FaqAskResult("LOCAL", match.get().answer(), traceId(), 0, null), "LOCAL_PHRASE");
            }
        }

        FaqAnswerCache.CachedAnswer cached = answerCache.get(tenantId, question, System.currentTimeMillis());
        if (cached != null) {
            return new Decision(true, config,
                    new FaqAskResult("LOCAL", cached.answer(), traceId(), 0, cached.suggestion()), "CACHE");
        }

        if (!config.remoteReady()) {
            return new Decision(true, config, degrade(config), "NOT_CONFIGURED");
        }

        long now = System.currentTimeMillis();
        if (!circuitBreaker.allow(tenantId, now)) {
            log.info("[faq] 熔断打开中，直接降级 tenant={} failures={}", tenantId, circuitBreaker.failures(tenantId));
            return new Decision(true, config, degrade(config), "BREAKER_OPEN");
        }

        if (!rateLimiter.tryAcquire(tenantId, userId(), config.rateLimitPerMinute())) {
            log.info("[faq] 提问过于频繁 tenant={} limit={}/min", tenantId, config.rateLimitPerMinute());
            return new Decision(true, config, new FaqAskResult("LOCAL",
                    "问得有点快，先歇一分钟。这期间常见问题我仍然可以直接答，比如「采购订单在哪里新建」「库存怎么查」。",
                    traceId(), 0, null), "RATE_LIMITED");
        }

        return new Decision(false, config, null, "REMOTE");
    }

    /** 远程成功：写缓存 + 关闭熔断。 */
    public void afterRemoteSuccess(String question, FaqAskResult result, FaqConfig config) {
        long tenantId = tenantId();
        circuitBreaker.onSuccess(tenantId);
        if (!shouldCache(result)) {
            if (result != null && "FALLBACK".equals(result.source())) {
                // 平台没找到答案：不缓存，换个人或下次提问可能就召回到了
                log.debug("[faq] 平台兜底答案不入缓存 tenant={}", tenantId);
            }
            return;
        }
        answerCache.put(tenantId, question, result.answer(), result.suggestion(), config.cacheTtlSeconds(),
                System.currentTimeMillis());
    }

    /** 远程失败：记一次熔断失败并返回降级答案。 */
    public FaqAskResult degradeAfterFailure(FaqConfig config, FaqClient.FaqException ex) {
        circuitBreaker.onFailure(tenantId(), System.currentTimeMillis());
        log.warn("[faq] 远程问答失败，降级返回 code={} msg={}", ex.code(), ex.getMessage());
        return degrade(config);
    }

    /** 兜底话术。 */
    public FaqAskResult degrade(FaqConfig config) {
        return new FaqAskResult("DEGRADED", config.degradeReply(), traceId(), 0, null);
    }

    /** 状态接口用：当前熔断状态与连续失败次数。 */
    public FaqCircuitBreaker.State breakerState() {
        return circuitBreaker.state(tenantId(), System.currentTimeMillis());
    }

    public int breakerFailures() {
        return circuitBreaker.failures(tenantId());
    }

    private static boolean shouldCache(FaqAskResult result) {
        if (result == null || result.answer() == null || result.answer().isBlank()) {
            return false;
        }
        String source = result.source();
        // 只缓存"真有内容"的答案：平台兜底、拒答、异常都不该被记住
        return "FAQ".equals(source) || "GENERATED".equals(source) || "CHITCHAT".equals(source);
    }

    private static long tenantId() {
        Long tenantId = TenantContext.getTenantId();
        return tenantId == null ? 0L : tenantId;
    }

    private static long userId() {
        Long userId = TenantContext.getUserId();
        return userId == null ? 0L : userId;
    }

    private static String traceId() {
        String traceId = com.liteerp.common.context.TraceContext.get();
        if (traceId != null && !traceId.isBlank()) {
            return traceId;
        }
        return java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }
}
