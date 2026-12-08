package com.liteerp.faq;

import com.liteerp.common.api.Result;
import com.liteerp.common.context.TenantContext;
import com.liteerp.common.exception.BizException;
import com.liteerp.common.exception.ErrorCode;
import com.liteerp.framework.audit.AuditLog;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/**
 * 智能客服的管理接口：通道围栏 + 敏感词。
 *
 * <p>接入配置（平台地址、appId、appSecret）仍在 {@code /api/system/faq} 下：那组接口是
 * "把助手接起来"，这组是"接起来之后怎么管人、管词"，权限也从 {@code sys:setting} 换成了
 * {@code cs:setting}——能改系统设置不代表能改客服出口，这两件事该分开。</p>
 *
 * <p>敏感词不写进审计日志原文：只记"加了几个词、什么动作"，避免违规词随审计表扩散。</p>
 */
@Tag(name = "47-智能客服配置")
@RestController
@RequestMapping("/api/cs/admin")
@PreAuthorize("hasAuthority('cs:setting')")
public class CsAdminController {

    private final CsFenceService fenceService;
    private final CsSensitiveWordService wordService;
    private final FaqGuardProperties guardProperties;
    private final CsOpenApiKeyService keyService;

    public CsAdminController(CsFenceService fenceService, CsSensitiveWordService wordService,
                             FaqGuardProperties guardProperties, CsOpenApiKeyService keyService) {
        this.fenceService = fenceService;
        this.wordService = wordService;
        this.guardProperties = guardProperties;
        this.keyService = keyService;
    }

    // ==================== 通道围栏 ====================

    @Operation(summary = "通道围栏列表", description = "按固定通道顺序返回，缺行用出厂值补齐")
    @GetMapping("/fences")
    public Result<List<FenceView>> fences() {
        List<FenceView> result = new ArrayList<>();
        for (CsFence fence : fenceService.list()) {
            result.add(FenceView.of(fence));
        }
        return Result.ok(result);
    }

    @Operation(summary = "保存通道围栏", description = "整行保存，保存后下一个请求生效")
    @PutMapping("/fences/{channel}")
    @AuditLog(module = "客服", action = "修改通道围栏")
    public Result<FenceView> saveFence(@PathVariable String channel, @Valid @RequestBody FenceRequest request) {
        CsFence fence = request.toFence(channel);
        fenceService.save(fence, TenantContext.getUserId());
        return Result.ok(FenceView.of(fence));
    }

    // ==================== 敏感词 ====================

    @Operation(summary = "敏感词列表", description = "只含租户自定义部分；内置词在代码里，不重复落库")
    @GetMapping("/sensitive-words")
    public Result<List<WordView>> words(@RequestParam(required = false) String category,
                                        @RequestParam(required = false) String keyword) {
        List<WordView> result = new ArrayList<>();
        for (CsSensitiveWord word : wordService.list()) {
            if (category != null && !category.isBlank() && !category.equalsIgnoreCase(word.category())) {
                continue;
            }
            if (keyword != null && !keyword.isBlank()
                    && (word.displayWord() == null || !word.displayWord().contains(keyword.trim()))) {
                continue;
            }
            result.add(WordView.of(word));
        }
        return Result.ok(result);
    }

    @Operation(summary = "新增或修改敏感词", description = "词条入库前归一化；同词同渠道不允许重复")
    @PostMapping("/sensitive-words")
    @AuditLog(module = "客服", action = "维护敏感词")
    public Result<Void> saveWord(@Valid @RequestBody WordRequest request) {
        wordService.save(request.toCommand(), TenantContext.getUserId());
        return Result.ok();
    }

    @Operation(summary = "删除敏感词")
    @DeleteMapping("/sensitive-words/{id}")
    @AuditLog(module = "客服", action = "删除敏感词")
    public Result<Void> deleteWord(@PathVariable Long id) {
        wordService.delete(id, TenantContext.getUserId());
        return Result.ok();
    }

    @Operation(summary = "检测一段文本", description = "发版前自测用：返回命中的词与动作，不改任何配置")
    @PostMapping("/sensitive-words/check")
    public Result<List<Map<String, Object>>> checkText(@Valid @RequestBody CheckRequest request) {
        String normalized = FaqGuard.normalize(request.text());
        String channel = request.channel() == null || request.channel().isBlank()
                ? null : request.channel().trim().toUpperCase();
        List<Map<String, Object>> hits = new ArrayList<>();
        // 全量返回：运营排障时要知道一句话踩了哪几个词，只给最强命中会漏掉并列词
        for (WordChecker.Hit hit : wordService.checkAll(normalized, channel, WordChecker.Scope.INPUT)) {
            hits.add(hitView(hit.word(), hit.category(), hit.action(), "TENANT"));
        }
        // 内置词也检一遍：运营最常问的就是"为什么这句话被内置词拦了"
        for (String word : guardProperties.blockedWords()) {
            String normalizedWord = FaqGuard.normalize(word);
            if (!normalizedWord.isEmpty() && normalized.contains(normalizedWord)) {
                hits.add(hitView(word, CsSensitiveWord.CAT_SENSITIVE, CsSensitiveWord.ACT_BLOCK, "BUILTIN"));
            }
        }
        return Result.ok(hits);
    }

    private static Map<String, Object> hitView(String word, String category, String action, String source) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("word", word);
        item.put("category", category);
        item.put("action", action);
        item.put("source", source);
        return item;
    }

    // ==================== 对外接入凭据 ====================

    @Operation(summary = "对外接入凭据列表", description = "只显示前缀，完整密钥只在新建/轮换时出现一次")
    @GetMapping("/openapi-keys")
    public Result<List<KeyView>> openapiKeys() {
        List<KeyView> result = new ArrayList<>();
        for (CsOpenApiClient client : keyService.list(TenantContext.getTenantId())) {
            result.add(KeyView.of(client));
        }
        return Result.ok(result);
    }

    @Operation(summary = "新建对外接入凭据", description = "响应里的 plainKey 只返回这一次，刷新后不可再取")
    @PostMapping("/openapi-keys")
    @AuditLog(module = "客服", action = "新建对外接入凭据")
    public Result<KeyIssuedView> createOpenapiKey(@Valid @RequestBody KeyRequest request) {
        CsOpenApiKeyService.Issued issued = keyService.create(TenantContext.getTenantId(), request.name().trim(),
                parseExpires(request.expiresAt()), TenantContext.getUserId());
        return Result.ok(KeyIssuedView.of(issued));
    }

    @Operation(summary = "轮换对外接入凭据", description = "旧密钥立即失效；同样只返回一次新明文")
    @PostMapping("/openapi-keys/{id}/rotate")
    @AuditLog(module = "客服", action = "轮换对外接入凭据")
    public Result<KeyIssuedView> rotateOpenapiKey(@PathVariable Long id) {
        CsOpenApiKeyService.Issued issued = keyService.rotate(TenantContext.getTenantId(), id,
                TenantContext.getUserId());
        return Result.ok(KeyIssuedView.of(issued));
    }

    @Operation(summary = "吊销对外接入凭据")
    @DeleteMapping("/openapi-keys/{id}")
    @AuditLog(module = "客服", action = "吊销对外接入凭据")
    public Result<Void> deleteOpenapiKey(@PathVariable Long id) {
        keyService.delete(TenantContext.getTenantId(), id);
        return Result.ok();
    }

    /** 支持前端日期控件常见的空格格式，也兼容 ISO 的 T 分隔。 */
    private static LocalDateTime parseExpires(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String value = text.trim();
        try {
            return value.contains("T")
                    ? LocalDateTime.parse(value)
                    : LocalDateTime.parse(value, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        } catch (DateTimeParseException ex) {
            throw BizException.of(ErrorCode.PARAM_ERROR, "有效期格式应为 yyyy-MM-dd HH:mm:ss");
        }
    }

    // ==================== DTO ====================

    /** 围栏视图：字段与前端表单一一对应。 */
    public record FenceView(String channel, boolean enabled, boolean requireLogin, String allowedRoles,
                            String serviceFrom, String serviceTo, int userPerMinute, int userPerDay,
                            int maxRounds, boolean allowRemote, boolean allowStream, boolean allowFeedback,
                            String fenceReply) {

        static FenceView of(CsFence fence) {
            return new FenceView(fence.channel(), fence.enabled(), fence.requireLogin(), fence.allowedRoles(),
                    fence.serviceFrom(), fence.serviceTo(), fence.userPerMinute(), fence.userPerDay(),
                    fence.maxRounds(), fence.allowRemote(), fence.allowStream(), fence.allowFeedback(),
                    fence.fenceReply());
        }
    }

    /**
     * 围栏保存请求。
     *
     * @param serviceFrom 服务开始时间 HH:mm，与 serviceTo 同时填或同时空
     * @param serviceTo   服务结束时间 HH:mm
     * @param allowedRoles 角色 code，逗号分隔，空表示不限
     * @param userPerMinute 每分钟上限，0 不限
     * @param userPerDay    每日上限，0 不限
     * @param maxRounds     单会话轮次，0 不限
     */
    public record FenceRequest(
            Boolean enabled,
            Boolean requireLogin,
            @Size(max = 255, message = "角色白名单不能超过 255 字") String allowedRoles,
            @Pattern(regexp = "^$|^([01]\\d|2[0-3]):[0-5]\\d$", message = "服务开始时间格式应为 HH:mm")
            String serviceFrom,
            @Pattern(regexp = "^$|^([01]\\d|2[0-3]):[0-5]\\d$", message = "服务结束时间格式应为 HH:mm")
            String serviceTo,
            Integer userPerMinute,
            Integer userPerDay,
            Integer maxRounds,
            Boolean allowRemote,
            Boolean allowStream,
            Boolean allowFeedback,
            @Size(max = 500, message = "围栏话术不能超过 500 字") String fenceReply) {

        CsFence toFence(String channel) {
            boolean hasFrom = serviceFrom != null && !serviceFrom.isBlank();
            boolean hasTo = serviceTo != null && !serviceTo.isBlank();
            if (hasFrom != hasTo) {
                throw com.liteerp.common.exception.BizException.of(
                        com.liteerp.common.exception.ErrorCode.PARAM_ERROR, "服务时段的开始和结束要同时填或同时留空");
            }
            return new CsFence(channel, Boolean.TRUE.equals(enabled), Boolean.TRUE.equals(requireLogin),
                    allowedRoles, hasFrom ? serviceFrom : null, hasTo ? serviceTo : null,
                    userPerMinute == null ? 20 : userPerMinute,
                    userPerDay == null ? 300 : userPerDay,
                    maxRounds == null ? 0 : maxRounds,
                    Boolean.TRUE.equals(allowRemote), Boolean.TRUE.equals(allowStream),
                    Boolean.TRUE.equals(allowFeedback), fenceReply);
        }
    }

    /** 敏感词视图。 */
    public record WordView(Long id, String word, String displayWord, String category, String action,
                           String scope, String channelScope, String reply, boolean enabled) {

        static WordView of(CsSensitiveWord word) {
            return new WordView(word.id(), word.word(), word.displayWord(), word.category(), word.action(),
                    word.scope(), word.channelScope(), word.reply(), word.enabled());
        }
    }

    /**
     * 词条保存请求。
     *
     * @param word  原词，服务端负责归一化后入库
     * @param action BLOCK / WARN / ALLOW
     * @param scope  INPUT / OUTPUT / BOTH
     */
    public record WordRequest(
            Long id,
            @NotBlank(message = "词条不能为空") @Size(max = 64, message = "词条不能超过 64 字") String word,
            @NotBlank(message = "类别不能为空") String category,
            @NotBlank(message = "动作不能为空") String action,
            String scope,
            @Size(max = 255, message = "适用通道不能超过 255 字") String channelScope,
            @Size(max = 500, message = "命中话术不能超过 500 字") String reply,
            Boolean enabled) {

        CsSensitiveWordService.WordCommand toCommand() {
            return new CsSensitiveWordService.WordCommand(id, word, category, action, scope, channelScope,
                    reply, enabled == null || enabled);
        }
    }

    /** 文本检测请求。 */
    public record CheckRequest(@NotBlank(message = "文本不能为空")
                               @Size(max = 500, message = "文本不能超过 500 字") String text,
                               String channel) {
    }

    /** 对外接入凭据视图。 */
    public record KeyView(Long id, String name, String keyPrefix, boolean enabled, String expiresAt,
                          String lastUsedAt, String createdAt) {

        static KeyView of(CsOpenApiClient client) {
            return new KeyView(client.id(), client.name(), client.keyPrefix(), client.enabled(),
                    text(client.expiresAt()), text(client.lastUsedAt()), text(client.createdAt()));
        }

        private static String text(LocalDateTime value) {
            return value == null ? null : value.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        }
    }

    /** 新建/轮换结果：plainKey 只出现这一次。 */
    public record KeyIssuedView(Long id, String name, String keyPrefix, String plainKey, String expiresAt) {

        static KeyIssuedView of(CsOpenApiKeyService.Issued issued) {
            CsOpenApiClient client = issued.client();
            return new KeyIssuedView(client.id(), client.name(), client.keyPrefix(), issued.plainKey(),
                    KeyView.text(client.expiresAt()));
        }
    }

    /** 新建凭据请求。 */
    public record KeyRequest(@NotBlank(message = "名称不能为空")
                             @Size(max = 64, message = "名称不能超过 64 字") String name,
                             String expiresAt) {
    }
}
