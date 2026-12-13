package com.liteerp.system.controller;

import com.liteerp.common.api.PageQuery;
import com.liteerp.common.api.PageResult;
import com.liteerp.common.api.Result;
import com.liteerp.framework.audit.AuditLog;
import com.liteerp.system.entity.SysTenant;
import com.liteerp.system.service.SysTenantService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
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

import java.time.LocalDateTime;

/**
 * 租户自助开通与生命周期管理。
 *
 * <p>这是"一套系统卖很多家"的关键：新客户不用 DBA 手工插库，
 * 开通接口一次调用就得到可登录的账套。</p>
 */
@Tag(name = "46-租户管理")
@RestController
@RequestMapping("/api/system/tenants")
@RequiredArgsConstructor
public class SysTenantController {

    private final SysTenantService tenantService;

    @Operation(summary = "租户分页")
    @GetMapping
    @PreAuthorize("hasAuthority('sys:tenant')")
    public Result<PageResult<SysTenant>> page(PageQuery query) {
        return Result.ok(tenantService.page(query));
    }

    @Operation(summary = "租户详情")
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('sys:tenant')")
    public Result<SysTenant> detail(@PathVariable Long id) {
        return Result.ok(tenantService.detail(id));
    }

    @Operation(summary = "开通租户（自动创建角色、授权与管理员）")
    @PostMapping
    @PreAuthorize("hasAuthority('sys:tenant')")
    @AuditLog(module = "系统", action = "开通租户")
    public Result<Long> create(@RequestBody SysTenantService.TenantCreateRequest request) {
        return Result.ok(tenantService.create(request));
    }

    @Operation(summary = "启用/停用租户")
    @PutMapping("/{id}/status")
    @PreAuthorize("hasAuthority('sys:tenant')")
    @AuditLog(module = "系统", action = "变更租户状态")
    public Result<Void> updateStatus(@PathVariable Long id, @RequestParam Integer status) {
        tenantService.updateStatus(id, status);
        return Result.ok();
    }

    @Operation(summary = "续期")
    @PutMapping("/{id}/expire")
    @PreAuthorize("hasAuthority('sys:tenant')")
    @AuditLog(module = "系统", action = "租户续期")
    public Result<Void> renew(@PathVariable Long id, @RequestParam String expireAt) {
        tenantService.renew(id, LocalDateTime.parse(expireAt));
        return Result.ok();
    }

    @Operation(summary = "删除前的影响面（用户、物料、往来单位、单据、发票条数）")
    @GetMapping("/{id}/impact")
    @PreAuthorize("hasAuthority('sys:tenant')")
    public Result<java.util.Map<String, Long>> impact(@PathVariable Long id) {
        return Result.ok(tenantService.impact(id));
    }

    @Operation(summary = "物理删除租户及其全部业务数据（需回填租户编码确认）")
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('sys:tenant')")
    @AuditLog(module = "系统", action = "删除租户")
    public Result<java.util.Map<String, Object>> delete(@PathVariable Long id,
                                                        @RequestParam String confirmCode) {
        return Result.ok(tenantService.delete(id, confirmCode));
    }
}