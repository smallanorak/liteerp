package com.liteerp.faq;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.liteerp.common.api.Result;
import com.liteerp.common.context.TraceContext;
import jakarta.annotation.PreDestroy;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 智能助手接口：本地优先，远程兜底，失败降级。
 *
 * <p>三层防线都在这条链路上：</p>
 * <ol>
 *   <li>业务护栏（{@link FaqGuard}）：敏感词、非业务话题在本地就拒掉，一次远程请求都不发；</li>
 *   <li>本地话术 + 缓存 + 限流 + 熔断（{@link FaqAnswerService}）：能本地答的绝不上网；</li>
 *   <li>降级：远程失败返回兜底话术并把 HTTP 状态保持 200，让用户看到"稍后再试"，
 *       而不是一个红色报错——助手答不上来不该影响他用 ERP 干活。</li>
 * </ol>
 *
 * <p>AppSecret 不落前端：前端只访问本同源接口，签名由后端完成。接口挂在登录态下
 * （SecurityConfig 的 {@code anyRequest().authenticated()} 已覆盖），且不加 {@code @AuditLog}，
 * 问答与反馈不刷审计日志。</p>
 *
 * <p>路径同时挂 {@code /api/faq} 与 {@code /api/cs}：前者是历史路径，前端与已有集成还在用；
 * 后者是"智能客服"模块对外的正式入口。一个版本后旧路径再下掉。</p>
 */
@RestController
@RequestMapping({"/api/faq", "/api/cs"})
public class FaqController {

    private static final Logger log = LoggerFactory.getLogger(FaqController.class);

    private static final long STREAM_TIMEOUT_MS = 60_000L;
    /** 有脱敏词时流式最多攒这么多字就切一块，避免"等一句话"等太久。 */
    private static final int MASK_FLUSH_CHARS = 160;

    private final FaqClient faqClient;
    private final FaqAnswerService answerService;
    private final FaqConfigService configService;
    private final FaqLocalPhraseService phraseService;
    private final FaqAnswerCache answerCache;
    private final FaqGuard guard;
    private final CsGateService gateService;
    private final ObjectMapper objectMapper;
    private final ExecutorService streamExecutor;

    public FaqController(FaqClient faqClient,
                         FaqAnswerService answerService,
                         FaqConfigService configService,
                         FaqLocalPhraseService phraseService,
                         FaqAnswerCache answerCache,
                         FaqGuard guard,
                         CsGateService gateService,
                         ObjectMapper objectMapper) {
        this.faqClient = faqClient;
        this.answerService = answerService;
        this.configService = configService;
        this.phraseService = phraseService;
        this.answerCache = answerCache;
        this.guard = guard;
        this.gateService = gateService;
        this.objectMapper = objectMapper;
        AtomicInteger seq = new AtomicInteger();
        this.streamExecutor = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "faq-stream-" + seq.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }

    @PreDestroy
    public void shutdown() {
        streamExecutor.shutdownNow();
    }

    /** 助手能力状态：前端据此决定是否展示悬浮入口、显示哪个欢迎语。 */
    @GetMapping("/status")
    public Result<Map<String, Object>> status(@RequestParam(required = false) String channel) {
        FaqConfig config = configService.effective();
        String effectiveChannel = channelOf(channel);
        CsGateService.Result gate = gateService.inspect(effectiveChannel);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("enabled", config.enabled() || config.localPhraseEnabled());
        data.put("remoteReady", config.remoteReady());
        data.put("source", config.source().name());
        data.put("title", config.title());
        data.put("greeting", config.greeting());
        data.put("localPhrase", config.localPhraseEnabled());
        data.put("phraseCount", phraseService.size());
        data.put("cacheTtlSeconds", config.cacheTtlSeconds());
        data.put("cacheSize", answerCache.size());
        data.put("rateLimitPerMinute", config.rateLimitPerMinute());
        data.put("circuit", answerService.breakerState().name());
        data.put("circuitFailures", answerService.breakerFailures());
        // 围栏结果：入口是否显示、现在能不能问、还剩几次，都由它决定
        data.put("channel", gate.channel());
        // channelEnabled 只表示"这个通道开没开"，不把时段/额度/角色算进来：
        // 否则用户刚问快了几次，状态一刷就把整个悬浮窗藏掉，连"先歇一分钟"都看不到
        data.put("channelEnabled", gate.fence().enabled());
        data.put("allowed", gate.allowed());
        data.put("fenceReason", gate.reason());
        data.put("fenceReply", gate.reply());
        data.put("remainingToday", gate.remainingToday());
        data.put("quotaStore", gateService.quotaStoreName());
        data.put("allowRemote", gate.fence().allowRemote());
        data.put("allowStream", gate.fence().allowStream());
        data.put("allowFeedback", gate.fence().allowFeedback());
        return Result.ok(data);
    }

    /** 普通问答：阻塞返回完整答案。 */
    @PostMapping("/ask")
    public Result<FaqAskResult> ask(@Valid @RequestBody FaqAskRequest request) {
        String channel = channelOf(request.channel());
        CsGateService.Result gate = gateService.admit(channel);
        if (!gate.allowed()) {
            log.info("[cs] 准入被拒 channel={} reason={} 摘要={}", gate.channel(), gate.reason(),
                    snippet(request.question()));
            return Result.ok(new FaqAskResult("FALLBACK", gate.reply(), currentTraceId(), 0, null));
        }

        FaqGuard.GuardResult input = guard.checkQuestion(request.question(), channel);
        if (!input.allowed()) {
            // 被词拦下不扣次数：拦住的是内容，不该算用户用掉一次咨询
            log.info("[faq] 问题被护栏拦截 verdict={} 摘要={}", input.verdict(), snippet(request.question()));
            return Result.ok(rejected(input));
        }

        CsGateService.Result quota = gateService.consume(channel, request.sessionId());
        if (!quota.allowed()) {
            log.info("[cs] 额度被拒 channel={} reason={} 摘要={}", quota.channel(), quota.reason(),
                    snippet(request.question()));
            return Result.ok(new FaqAskResult("FALLBACK", quota.reply(), currentTraceId(), 0, null));
        }

        FaqAnswerService.Decision decision = answerService.decide(request.question(), channel);
        if (decision.local()) {
            log.info("[faq] 本地作答 reason={} 摘要={}", decision.reason(), snippet(request.question()));
            return Result.ok(localChecked(decision.result(), channel));
        }

        try {
            FaqAskResult result = faqClient.ask(decision.config(), request.question(),
                    request.topK(), request.sessionId());
            FaqGuard.AnswerDecision output = guard.filterAnswer(result.answer(), channel);
            if (!output.allowed()) {
                log.warn("[faq] 答案被护栏替换 verdict={} traceId={}", output.verdict(), result.traceId());
                return Result.ok(new FaqAskResult("FALLBACK", output.reply(), result.traceId(), result.costMs(), null));
            }
            answerService.afterRemoteSuccess(request.question(), result, decision.config());
            if (!output.text().equals(result.answer())) {
                // 脱敏后文本与原文不同：缓存仍存原文（同问同答），返回给用户的是过滤后的版本
                return Result.ok(new FaqAskResult(result.source(), output.text(), result.traceId(),
                        result.costMs(), result.suggestion()));
            }
            return Result.ok(result);
        } catch (FaqClient.FaqException ex) {
            return Result.ok(answerService.degradeAfterFailure(decision.config(), ex));
        }
    }

    /** 流式问答：SSE 透传 FAQ Platform 的 start / delta / done / error 事件。 */
    @PostMapping(value = "/ask/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter askStream(@Valid @RequestBody FaqAskRequest request) {
        SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT_MS);
        String channel = channelOf(request.channel());
        CsGateService.Result gate = gateService.admit(channel);
        if (!gate.allowed()) {
            log.info("[cs] 流式准入被拒 channel={} reason={} 摘要={}", gate.channel(), gate.reason(),
                    snippet(request.question()));
            streamExecutor.execute(TraceContext.wrap(() -> sendSynthetic(emitter, gate.reply(), "FALLBACK", null)));
            return emitter;
        }

        FaqGuard.GuardResult input = guard.checkQuestion(request.question(), channel);
        if (!input.allowed()) {
            // 拦截的问题不发起上游请求，直接按 SSE 协议合成一轮问答，
            // 前端事件处理逻辑（delta 追加、done 取 traceId）不用改。
            log.info("[faq] 流式问题被护栏拦截 verdict={} 摘要={}", input.verdict(), snippet(request.question()));
            streamExecutor.execute(TraceContext.wrap(() -> sendSynthetic(emitter, input.reply(), "FALLBACK", null)));
            return emitter;
        }

        CsGateService.Result quota = gateService.consume(channel, request.sessionId());
        if (!quota.allowed()) {
            log.info("[cs] 流式额度被拒 channel={} reason={} 摘要={}", quota.channel(), quota.reason(),
                    snippet(request.question()));
            streamExecutor.execute(TraceContext.wrap(() -> sendSynthetic(emitter, quota.reply(), "FALLBACK", null)));
            return emitter;
        }

        FaqAnswerService.Decision decision = answerService.decide(request.question(), channel);
        if (decision.local()) {
            // 本地话术 / 缓存 / 限流 / 熔断：一样用 SSE 回，前端不必区分来源
            log.info("[faq] 流式本地作答 reason={} 摘要={}", decision.reason(), snippet(request.question()));
            FaqAskResult local = localChecked(decision.result(), channel);
            streamExecutor.execute(TraceContext.wrap(
                    () -> sendSynthetic(emitter, local.answer(), local.source(), local.traceId())));
            return emitter;
        }

        // faq-stream-N 与请求线程不同，必须把 traceId 带过去，否则流式日志里没有号
        streamExecutor.execute(TraceContext.wrap(
                () -> streamRemote(emitter, request.question(), request.topK(), request.sessionId(),
                        channel, decision.config())));
        return emitter;
    }

    /** 提交有用 / 无用反馈。未接入远程时直接忽略：本地话术的答案没有平台侧 traceId 可评。 */
    @PostMapping("/feedback")
    public Result<Void> feedback(@Valid @RequestBody FaqFeedbackRequest request) {
        FaqConfig config = configService.effective();
        if (!config.remoteReady()) {
            log.debug("[faq] 未接入远程，反馈忽略 traceId={}", request.traceId());
            return Result.ok();
        }
        try {
            faqClient.feedback(config, request.traceId(), request.faqId(), Boolean.TRUE.equals(request.useful()),
                    request.remark());
            return Result.ok();
        } catch (FaqClient.FaqException ex) {
            // 反馈丢了不该打扰用户：记日志，页面照常显示"已提交"
            log.warn("[faq] 反馈提交失败 code={} msg={}", ex.code(), ex.getMessage());
            return Result.ok();
        }
    }

    // ==================== 内部实现 ====================

    /** 远程流式透传：边转发边攒文本，攒够一轮再写缓存、再过输出护栏。 */
    private void streamRemote(SseEmitter emitter, String question, Integer topK, String sessionId,
                              String channel, FaqConfig config) {
        StringBuilder collected = new StringBuilder();
        StreamState state = new StreamState();
        // 只有存在脱敏词时才整块缓冲；没有脱敏词保持逐 delta 透传，延迟不变
        boolean maskMode = guard.hasMask(channel);
        int maskKeep = Math.max(0, Math.min(guard.maxMaskLength(channel) - 1, 64));
        StringBuilder pending = new StringBuilder();
        try {
            faqClient.askStream(config, question, topK, sessionId, (event, data) -> {
                if ("delta".equals(event)) {
                    String text = readField(data, "text");
                    if (text != null) {
                        collected.append(text);
                        if (maskMode) {
                            pending.append(text);
                            flushMasked(emitter, pending, collected, channel, state, maskKeep, false);
                            return;
                        }
                    }
                    // 流式不能"撤回"已发出的内容，所以在发之前就查敏感词：
                    // 命中即停止继续下发，并把已发出的那句截断提示补上
                    FaqGuard.GuardResult output = answerService.checkOutput(collected.toString(), channel);
                    if (!output.allowed() && !state.stopped) {
                        state.stopped = true;
                        send(emitter, "delta", Map.of("text", "\n\n（以上内容被安全策略拦截，已停止输出）"));
                        throw new StopStreaming();
                    }
                }
                if ("done".equals(event)) {
                    if (maskMode && !state.stopped) {
                        flushMasked(emitter, pending, collected, channel, state, maskKeep, true);
                    }
                    state.source = readField(data, "source");
                    state.traceId = readField(data, "traceId");
                }
                send(emitter, event, data);
            });
            if (collected.length() > 0) {
                FaqAskResult result = new FaqAskResult(
                        state.source == null ? "FAQ" : state.source, collected.toString(),
                        state.traceId, 0, null);
                answerService.afterRemoteSuccess(question, result, config);
            } else {
                answerService.afterRemoteSuccess(question, null, config);
            }
            emitter.complete();
        } catch (StopStreaming ex) {
            emitter.complete();
        } catch (StreamClosedException ex) {
            // 客户端主动断开，正常结束
        } catch (FaqClient.FaqException ex) {
            if (collected.length() == 0) {
                // 一个字都没发出去，换成降级话术，别让用户看到报错
                FaqAskResult degrade = answerService.degradeAfterFailure(config, ex);
                sendSynthetic(emitter, degrade.answer(), degrade.source(), degrade.traceId());
            } else {
                // 已经流了半截再说"失败"没意义，按正常结束处理并记熔断
                answerService.degradeAfterFailure(config, ex);
                emitter.complete();
            }
        } catch (Exception ex) {
            log.warn("[faq] 流式问答异常", ex);
            if (collected.length() == 0) {
                sendSynthetic(emitter, config.degradeReply(), "DEGRADED", null);
            } else {
                emitter.complete();
            }
        }
    }

    /**
     * 有脱敏词时按句/按长度切块下发。
     *
     * <p>保留 {@code maskKeep} 个字符的回看窗口，防止一个词正好被切在两块之间：
     * 前一块只发到切点之前，后一块从切点重新拼，词不会漏。</p>
     */
    private void flushMasked(SseEmitter emitter, StringBuilder pending, StringBuilder collected,
                             String channel, StreamState state, int maskKeep, boolean force) {
        if (state.stopped || pending.length() == 0) {
            return;
        }
        int cut = maskCut(pending, force, maskKeep);
        if (cut <= 0) {
            return;
        }
        // 整段累计文本先过一遍，保证被切块隔开的 BLOCK 词也能拦住
        FaqGuard.AnswerDecision whole = guard.filterAnswer(collected.toString(), channel);
        if (!whole.allowed()) {
            stopForSafety(emitter, state);
        }
        String chunk = pending.substring(0, cut);
        pending.delete(0, cut);
        FaqGuard.AnswerDecision filtered = guard.filterAnswer(chunk, channel);
        if (!filtered.allowed()) {
            stopForSafety(emitter, state);
        }
        if (!filtered.text().isEmpty()) {
            send(emitter, "delta", Map.of("text", filtered.text()));
        }
    }

    private static int maskCut(StringBuilder pending, boolean force, int maskKeep) {
        if (force) {
            return pending.length();
        }
        for (int i = pending.length() - 1; i >= 0; i--) {
            char c = pending.charAt(i);
            if (c == '。' || c == '！' || c == '？' || c == '!' || c == '?' || c == '\n') {
                return i + 1;
            }
        }
        if (pending.length() >= MASK_FLUSH_CHARS) {
            return Math.max(1, pending.length() - maskKeep);
        }
        return 0;
    }

    private static void stopForSafety(SseEmitter emitter, StreamState state) {
        if (!state.stopped) {
            state.stopped = true;
            send(emitter, "delta", Map.of("text", "\n\n（以上内容被安全策略拦截，已停止输出）"));
        }
        throw new StopStreaming();
    }

    private void sendSynthetic(SseEmitter emitter, String text, String source, String traceId) {
        String id = traceId == null || traceId.isBlank() ? currentTraceId() : traceId;
        try {
            emitter.send(SseEmitter.event().name("start").data(Map.of("traceId", id)));
            emitter.send(SseEmitter.event().name("delta").data(Map.of("text", text == null ? "" : text)));
            emitter.send(SseEmitter.event().name("done")
                    .data(Map.of("traceId", id, "source", source == null ? "FALLBACK" : source, "costMs", 0)));
            emitter.complete();
        } catch (Exception ex) {
            // 客户端已断开或发送失败，直接结束
            emitter.completeWithError(ex);
        }
    }

    /** 发一个 SSE 事件；客户端断开时转成内部异常，让上层结束本轮。 */
    private static void send(SseEmitter emitter, String event, Object data) {
        try {
            emitter.send(SseEmitter.event().name(event).data(data));
        } catch (Exception ex) {
            throw new StreamClosedException(ex);
        }
    }

    /** 拦截后的同步回复：source 用 FALLBACK，前端按普通答案展示，不做错误处理。 */
    private static FaqAskResult rejected(FaqGuard.GuardResult guardResult) {
        return new FaqAskResult("FALLBACK", guardResult.reply(), currentTraceId(), 0, null);
    }

    /**
     * 本地话术也要过输出复检。
     *
     * <p>话术是管理员写的，但"管理员配置的内容"和"可以发给终端用户的内容"是两件事：
     * 租户要是把违规表述写进话术，输出侧不该原样放出去。命中 BLOCK 就换成拒答话术，
     * 命中 MASK 则返回替换后的文本，不吞掉这一问。</p>
     */
    private FaqAskResult localChecked(FaqAskResult local, String channel) {
        FaqGuard.AnswerDecision output = guard.filterAnswer(local.answer(), channel);
        if (!output.allowed()) {
            log.warn("[faq] 本地答案被护栏替换 verdict={} source={}", output.verdict(), local.source());
            return new FaqAskResult("FALLBACK", output.reply(), local.traceId(), local.costMs(), null);
        }
        if (!output.text().equals(local.answer())) {
            return new FaqAskResult(local.source(), output.text(), local.traceId(), local.costMs(), local.suggestion());
        }
        return local;
    }

    private String readField(String json, String field) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(json);
            JsonNode value = node.get(field);
            return value == null || value.isNull() ? null : value.asText();
        } catch (Exception ex) {
            return null;
        }
    }

    private static String currentTraceId() {
        String traceId = TraceContext.get();
        if (traceId != null && !traceId.isBlank()) {
            return traceId;
        }
        return java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    /** 日志只留摘要：被拦截的问题可能涉及违规内容，不整段落盘。 */
    private static String snippet(String question) {
        String text = question == null ? "" : question.strip();
        return text.length() <= 24 ? text : text.substring(0, 24) + "…";
    }

    /**
     * 通道缺省为站内悬浮窗；未知通道也回落到站内。
     *
     * <p>必须做白名单校验：围栏按通道取行，未知值会拿到"出厂开放"的默认围栏，
     * 还会绕过只在特定通道生效的词——等于给了一个改字符串就绕开限制的口子。</p>
     */
    private static String channelOf(String channel) {
        if (channel == null || channel.isBlank()) {
            return CsFence.WEB_WIDGET;
        }
        String value = channel.trim().toUpperCase();
        return CsFence.CHANNELS.contains(value) ? value : CsFence.WEB_WIDGET;
    }

    /** 内部标记：SSE 客户端断开时中断透传。 */
    private static final class StreamClosedException extends RuntimeException {
        StreamClosedException(Throwable cause) {
            super(cause);
        }
    }

    /** 内部标记：输出护栏命中，停止继续下发。 */
    private static final class StopStreaming extends RuntimeException {
        StopStreaming() {
            super("output blocked", null, false, false);
        }
    }

    /** 一轮流式问答的中间状态。 */
    private static final class StreamState {
        private String source;
        private String traceId;
        private boolean stopped;
    }
}
