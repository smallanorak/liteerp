package com.liteerp.faq;

import com.liteerp.common.api.Result;
import com.liteerp.common.context.TenantContext;
import com.liteerp.common.context.TraceContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 对外接入：第三方系统用 {@code X-CS-Key} 调同步问答。
 *
 * <p>不复用登录态：外部系统没有 ERP 账号，也不该为了问一句话建一个人。凭据只代表
 * "某个租户允许这个集成进来"，进来之后仍然走同一套围栏、敏感词、话术、额度与熔断——
 * 对外通道不是后门，只是另一个入口。</p>
 *
 * <p>只提供同步问答：流式对第三方 SDK 的要求高，先把"能问、答得对、拦得住"做扎实。
 * 凭据校验后设置租户与主体，{@code finally} 必须清掉——线程复用会把上一个租户带给下一个请求。</p>
 */
@Tag(name = "48-智能客服对外接入")
@RestController
@RequestMapping("/api/cs/openapi")
public class CsOpenApiController {

    private static final Logger log = LoggerFactory.getLogger(CsOpenApiController.class);

    private final CsOpenApiKeyService keyService;
    private final CsGateService gateService;
    private final FaqGuard guard;
    private final FaqAnswerService answerService;
    private final FaqClient faqClient;

    public CsOpenApiController(CsOpenApiKeyService keyService, CsGateService gateService, FaqGuard guard,
                               FaqAnswerService answerService, FaqClient faqClient) {
        this.keyService = keyService;
        this.gateService = gateService;
        this.guard = guard;
        this.answerService = answerService;
        this.faqClient = faqClient;
    }

    @Operation(summary = "对外问答", description = "请求头 X-CS-Key；只同步返回，不支持流式")
    @PostMapping("/ask")
    public ResponseEntity<Result<FaqAskResult>> ask(
            @RequestHeader(value = "X-CS-Key", required = false) String key,
            @Valid @RequestBody FaqAskRequest request) {
        CsOpenApiClient client = keyService.authenticate(key);
        if (client == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Result.fail(401, "接入凭据无效、已过期或已停用"));
        }

        TenantContext.set(client.tenantId(), null, "openapi:" + client.keyPrefix());
        CsSubjectContext.set(CsSubject.openapi(client.id()));
        try {
            return ResponseEntity.ok(Result.ok(answer(client, request)));
        } finally {
            CsSubjectContext.clear();
            TenantContext.clear();
        }
    }

    private FaqAskResult answer(CsOpenApiClient client, FaqAskRequest request) {
        String channel = CsFence.OPENAPI;
        CsGateService.Result gate = gateService.admit(channel);
        if (!gate.allowed()) {
            log.info("[cs] 对外接入被拒 client={} reason={} 摘要={}", client.id(), gate.reason(),
                    snippet(request.question()));
            return new FaqAskResult("FALLBACK", gate.reply(), traceId(), 0, null);
        }

        FaqGuard.GuardResult input = guard.checkQuestion(request.question(), channel);
        if (!input.allowed()) {
            log.info("[cs] 对外问题被护栏拦截 client={} verdict={} 摘要={}", client.id(), input.verdict(),
                    snippet(request.question()));
            return new FaqAskResult("FALLBACK", input.reply(), traceId(), 0, null);
        }

        CsGateService.Result quota = gateService.consume(channel, request.sessionId());
        if (!quota.allowed()) {
            log.info("[cs] 对外额度被拒 client={} reason={} 摘要={}", client.id(), quota.reason(),
                    snippet(request.question()));
            return new FaqAskResult("FALLBACK", quota.reply(), traceId(), 0, null);
        }

        FaqAnswerService.Decision decision = answerService.decide(request.question(), channel);
        if (decision.local()) {
            return localChecked(decision.result(), channel);
        }
        try {
            FaqAskResult result = faqClient.ask(decision.config(), request.question(),
                    request.topK(), request.sessionId());
            FaqGuard.AnswerDecision output = guard.filterAnswer(result.answer(), channel);
            if (!output.allowed()) {
                return new FaqAskResult("FALLBACK", output.reply(), result.traceId(), result.costMs(), null);
            }
            answerService.afterRemoteSuccess(request.question(), result, decision.config());
            if (!output.text().equals(result.answer())) {
                return new FaqAskResult(result.source(), output.text(), result.traceId(),
                        result.costMs(), result.suggestion());
            }
            return result;
        } catch (FaqClient.FaqException ex) {
            return answerService.degradeAfterFailure(decision.config(), ex);
        }
    }

    private FaqAskResult localChecked(FaqAskResult local, String channel) {
        FaqGuard.AnswerDecision output = guard.filterAnswer(local.answer(), channel);
        if (!output.allowed()) {
            return new FaqAskResult("FALLBACK", output.reply(), local.traceId(), local.costMs(), null);
        }
        if (!output.text().equals(local.answer())) {
            return new FaqAskResult(local.source(), output.text(), local.traceId(), local.costMs(),
                    local.suggestion());
        }
        return local;
    }

    private static String traceId() {
        String trace = TraceContext.get();
        return trace == null || trace.isBlank()
                ? java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 16)
                : trace;
    }

    private static String snippet(String question) {
        String text = question == null ? "" : question.strip();
        return text.length() <= 24 ? text : text.substring(0, 24) + "…";
    }
}
