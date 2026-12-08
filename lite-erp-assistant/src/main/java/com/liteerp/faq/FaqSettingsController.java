package com.liteerp.faq;

import com.liteerp.common.api.Result;
import com.liteerp.common.context.TenantContext;
import com.liteerp.framework.audit.AuditLog;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 智能助手接入配置与本地话术管理（系统设置页用）。
 *
 * <p>为什么放在 ERP 而不是让它去 FAQ 平台控制台配：需要配的只有三个值（地址、appId、appSecret），
 * 但"配完能不能通"只有 ERP 自己知道（签名算法、超时、租户归属都在这一侧）。
 * 把测试连接放在同一个页面，管理员配完当场就能验证，不用两边来回切。</p>
 *
 * <p>权限统一用 {@code sys:setting}：改这里等于改整个租户的助手出口，和改公司抬头不是一个量级。</p>
 */
@Tag(name = "46-智能助手接入")
@RestController
@RequestMapping("/api/system/faq")
@PreAuthorize("hasAuthority('sys:setting')")
public class FaqSettingsController {

    private final FaqConfigService configService;
    private final FaqPhraseService phraseService;
    private final FaqClient faqClient;

    public FaqSettingsController(FaqConfigService configService, FaqPhraseService phraseService,
                                 FaqClient faqClient) {
        this.configService = configService;
        this.phraseService = phraseService;
        this.faqClient = faqClient;
    }

    @Operation(summary = "读取接入配置", description = "appSecret 只回掩码")
    @GetMapping("/config")
    public Result<FaqConfigView> config() {
        return Result.ok(configService.view());
    }

    @Operation(summary = "保存接入配置", description = "保存后立即生效，不需要重启")
    @PutMapping("/config")
    @AuditLog(module = "系统", action = "修改智能助手接入配置")
    public Result<FaqConfigView> save(@Valid @RequestBody FaqConfigCommand command) {
        return Result.ok(configService.save(command, TenantContext.getUserId()));
    }

    @Operation(summary = "测试连接", description = "用当前配置发一条探测问题，返回耗时或失败原因")
    @PostMapping("/config/test")
    public Result<Map<String, Object>> test() {
        FaqConfig config = configService.effective();
        Map<String, Object> data = new LinkedHashMap<>();
        if (!config.remoteReady()) {
            data.put("ok", false);
            data.put("message", "还没配齐服务地址 / appId / appSecret");
            return Result.ok(data);
        }
        try {
            long costMs = faqClient.ping(config);
            configService.recordTestResult(true, "连接正常，耗时 " + costMs + " ms");
            data.put("ok", true);
            data.put("costMs", costMs);
            data.put("message", "连接正常");
        } catch (FaqClient.FaqException ex) {
            String message = ex.code() + " " + ex.getMessage();
            configService.recordTestResult(false, message);
            data.put("ok", false);
            data.put("code", ex.code());
            data.put("message", ex.getMessage());
        }
        return Result.ok(data);
    }

    @Operation(summary = "本地话术列表", description = "只含租户自定义部分，内置话术在前端固定展示")
    @GetMapping("/phrases")
    public Result<List<FaqPhraseService.PhraseView>> phrases() {
        return Result.ok(phraseService.list());
    }

    @Operation(summary = "新增或修改本地话术")
    @PostMapping("/phrases")
    @AuditLog(module = "系统", action = "维护本地话术")
    public Result<Void> savePhrase(@Valid @RequestBody PhraseRequest request) {
        phraseService.save(new FaqPhraseService.PhraseCommand(request.id(), request.title(), request.keywords(),
                request.answer(), request.category(), request.channelScope(), request.sortNo(), request.enabled()),
                TenantContext.getUserId());
        return Result.ok();
    }

    @Operation(summary = "删除本地话术")
    @DeleteMapping("/phrases/{id}")
    @AuditLog(module = "系统", action = "删除本地话术")
    public Result<Void> deletePhrase(@PathVariable Long id) {
        phraseService.delete(id, TenantContext.getUserId());
        return Result.ok();
    }

    /**
     * @param id           为空表示新增
     * @param title        话术标题
     * @param keywords     关键词，多个用逗号分隔；问题里包含任一关键词即命中
     * @param answer       回复内容
     * @param category     运营分类标签，只用于列表分组，不参与匹配
     * @param channelScope 生效通道，空表示全通道；可选 WEB_WIDGET/MOBILE_WEB/OPENAPI
     * @param sortNo       排序，越小越靠前
     * @param enabled      是否启用
     */
    public record PhraseRequest(
            Long id,
            @NotBlank(message = "标题不能为空") @Size(max = 64, message = "标题不能超过 64 字") String title,
            @NotBlank(message = "关键词不能为空") @Size(max = 255, message = "关键词不能超过 255 字") String keywords,
            @NotBlank(message = "回复内容不能为空") @Size(max = 1000, message = "回复内容不能超过 1000 字") String answer,
            @Size(max = 32, message = "分类不能超过 32 字") String category,
            @Size(max = 32, message = "通道标识不能超过 32 字") String channelScope,
            Integer sortNo,
            Boolean enabled) {}
}
