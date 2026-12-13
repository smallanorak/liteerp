package com.liteerp.sales.controller;

import com.liteerp.common.api.DocDateQuery;
import com.liteerp.common.api.PageResult;
import com.liteerp.common.api.Result;
import com.liteerp.framework.audit.AuditLog;
import com.liteerp.sales.dto.SalesOrderDetail;
import com.liteerp.sales.dto.SalesOrderRequest;
import com.liteerp.sales.dto.SalesShipmentDetail;
import com.liteerp.sales.dto.SalesShipmentRequest;
import com.liteerp.sales.entity.SalOrder;
import com.liteerp.sales.entity.SalReturn;
import com.liteerp.sales.entity.SalShipment;
import com.liteerp.sales.service.SalReturnService;
import com.liteerp.sales.service.SalesOrderService;
import com.liteerp.sales.service.SalesShipmentService;
import com.liteerp.workflow.dto.ApprovalResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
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

/**
 * 销售接口。权限码与采购对称：订单 {@code sal:order}、出库 {@code sal:shipment}、
 * 红冲 {@code sal:reverse}——红冲会按原成本回补库存并作废应收，必须单独授权。
 */
@Tag(name = "32-销售")
@RestController
@RequestMapping("/api/sal")
@RequiredArgsConstructor
public class SalesController {

    private final SalesOrderService orderService;
    private final SalesShipmentService shipmentService;
    private final SalReturnService returnService;

    @Operation(summary = "销售订单分页")
    @GetMapping("/orders")
    public Result<PageResult<SalOrder>> orders(DocDateQuery query,
                                               @RequestParam(required = false) String status) {
        return Result.ok(orderService.page(query, status));
    }

    @Operation(summary = "销售订单详情")
    @GetMapping("/orders/{id}")
    public Result<SalesOrderDetail> orderDetail(@PathVariable Long id) {
        return Result.ok(orderService.detail(id));
    }

    @Operation(summary = "客户信用额度使用情况")
    @GetMapping("/customers/{customerId}/credit")
    public Result<SalesOrderService.CreditSnapshot> credit(@PathVariable Long customerId,
                                                           @RequestParam(required = false) Long orderId) {
        return Result.ok(orderService.creditSnapshot(customerId, orderId));
    }

    @Operation(summary = "最近成交价：该客户 / 该物料上一次卖出多少钱")
    @GetMapping("/materials/{materialId}/last-deal")
    public Result<SalesOrderService.LastDeal> lastDeal(@PathVariable Long materialId,
                                                       @RequestParam(required = false) Long customerId) {
        return Result.ok(orderService.lastDeal(materialId, customerId));
    }

    @Operation(summary = "保存销售订单（草稿）")
    @PostMapping("/orders")
    @PreAuthorize("hasAuthority('sal:order')")
    @AuditLog(module = "销售", action = "保存销售订单")
    public Result<Long> saveOrder(@Valid @RequestBody SalesOrderRequest request) {
        return Result.ok(orderService.save(request));
    }

    @Operation(summary = "修改销售订单（仅草稿）")
    @PutMapping("/orders/{id}")
    @PreAuthorize("hasAuthority('sal:order')")
    @AuditLog(module = "销售", action = "修改销售订单")
    public Result<Long> updateOrder(@PathVariable Long id,
                                    @Valid @RequestBody SalesOrderRequest request) {
        request.setId(id);
        return Result.ok(orderService.save(request));
    }

    @Operation(summary = "提交销售订单（走审批流；未配流程则直接确认）")
    @PostMapping("/orders/{id}/confirm")
    @PreAuthorize("hasAuthority('sal:order')")
    @AuditLog(module = "销售", action = "提交销售订单")
    public Result<ApprovalResult> confirmOrder(@PathVariable Long id) {
        return Result.ok(orderService.submit(id));
    }

    @Operation(summary = "关闭销售订单")
    @PostMapping("/orders/{id}/close")
    @PreAuthorize("hasAuthority('sal:order')")
    @AuditLog(module = "销售", action = "关闭销售订单")
    public Result<Void> closeOrder(@PathVariable Long id) {
        orderService.close(id);
        return Result.ok();
    }

    @Operation(summary = "作废销售订单")
    @PostMapping("/orders/{id}/cancel")
    @PreAuthorize("hasAuthority('sal:order')")
    @AuditLog(module = "销售", action = "作废销售订单")
    public Result<Void> cancelOrder(@PathVariable Long id) {
        orderService.cancel(id);
        return Result.ok();
    }

    @Operation(summary = "删除销售订单")
    @DeleteMapping("/orders/{id}")
    @PreAuthorize("hasAuthority('sal:order')")
    @AuditLog(module = "销售", action = "删除销售订单")
    public Result<Void> deleteOrder(@PathVariable Long id) {
        orderService.delete(id);
        return Result.ok();
    }

    @Operation(summary = "出库单分页")
    @GetMapping("/shipments")
    public Result<PageResult<SalShipment>> shipments(DocDateQuery query,
                                                     @RequestParam(required = false) String status) {
        return Result.ok(shipmentService.page(query, status));
    }

    @Operation(summary = "出库单详情")
    @GetMapping("/shipments/{id}")
    public Result<SalesShipmentDetail> shipmentDetail(@PathVariable Long id) {
        return Result.ok(shipmentService.detail(id));
    }

    @Operation(summary = "保存出库单（草稿）")
    @PostMapping("/shipments")
    @PreAuthorize("hasAuthority('sal:shipment')")
    @AuditLog(module = "销售", action = "保存出库单")
    public Result<Long> saveShipment(@Valid @RequestBody SalesShipmentRequest request) {
        return Result.ok(shipmentService.save(request));
    }

    @Operation(summary = "修改销售出库单（仅草稿）")
    @PutMapping("/shipments/{id}")
    @PreAuthorize("hasAuthority('sal:shipment')")
    @AuditLog(module = "销售", action = "修改出库单")
    public Result<Long> updateShipment(@PathVariable Long id,
                                       @Valid @RequestBody SalesShipmentRequest request) {
        request.setId(id);
        return Result.ok(shipmentService.save(request));
    }

    @Operation(summary = "确认出库（联动库存与应收）")
    @PostMapping("/shipments/{id}/confirm")
    @PreAuthorize("hasAuthority('sal:shipment')")
    @AuditLog(module = "销售", action = "确认出库")
    public Result<Void> confirmShipment(@PathVariable Long id) {
        shipmentService.confirm(id);
        return Result.ok();
    }

    @Operation(summary = "红冲已确认的出库单（反向库存 + 作废应收）")
    @PostMapping("/shipments/{id}/reverse")
    @PreAuthorize("hasAuthority('sal:reverse')")
    @AuditLog(module = "销售", action = "红冲出库单")
    public Result<Void> reverseShipment(@PathVariable Long id,
                                        @RequestParam(required = false) String reason) {
        shipmentService.reverse(id, reason);
        return Result.ok();
    }

    @Operation(summary = "作废出库单")
    @PostMapping("/shipments/{id}/cancel")
    @PreAuthorize("hasAuthority('sal:shipment')")
    @AuditLog(module = "销售", action = "作废出库单")
    public Result<Void> cancelShipment(@PathVariable Long id) {
        shipmentService.cancel(id);
        return Result.ok();
    }

    @Operation(summary = "删除出库单")
    @DeleteMapping("/shipments/{id}")
    @PreAuthorize("hasAuthority('sal:shipment')")
    @AuditLog(module = "销售", action = "删除出库单")
    public Result<Void> deleteShipment(@PathVariable Long id) {
        shipmentService.delete(id);
        return Result.ok();
    }

    // ---------------- 销售退货 ----------------

    @Operation(summary = "退货单分页")
    @GetMapping("/returns")
    public Result<PageResult<SalReturn>> returns(DocDateQuery query,
                                                 @RequestParam(required = false) String status) {
        return Result.ok(returnService.page(query, status));
    }

    @Operation(summary = "退货单详情")
    @GetMapping("/returns/{id}")
    public Result<SalReturnService.ReturnDetail> returnDetail(@PathVariable Long id) {
        return Result.ok(returnService.detail(id));
    }

    @Operation(summary = "按原出库单生成退货草稿（带出可退数量）")
    @GetMapping("/returns/draft/{shipmentId}")
    public Result<SalReturnService.ReturnDetail> returnDraft(@PathVariable Long shipmentId) {
        return Result.ok(returnService.draftFromShipment(shipmentId));
    }

    @Operation(summary = "保存退货单（草稿）")
    @PostMapping("/returns")
    @PreAuthorize("hasAuthority('sal:return')")
    @AuditLog(module = "销售", action = "保存退货单")
    public Result<Long> saveReturn(@RequestBody SalReturnService.ReturnRequest request) {
        return Result.ok(returnService.save(request));
    }

    @Operation(summary = "修改销售退货单（仅草稿）")
    @PutMapping("/returns/{id}")
    @PreAuthorize("hasAuthority('sal:return')")
    @AuditLog(module = "销售", action = "修改退货单")
    public Result<Long> updateReturn(@PathVariable Long id,
                                     @RequestBody SalReturnService.ReturnRequest request) {
        request.setId(id);
        return Result.ok(returnService.save(request));
    }

    @Operation(summary = "确认退货（回补库存 + 冲减应收）")
    @PostMapping("/returns/{id}/confirm")
    @PreAuthorize("hasAuthority('sal:return')")
    @AuditLog(module = "销售", action = "确认退货")
    public Result<Void> confirmReturn(@PathVariable Long id) {
        returnService.confirm(id);
        return Result.ok();
    }

    @Operation(summary = "红冲退货单")
    @PostMapping("/returns/{id}/reverse")
    @PreAuthorize("hasAuthority('sal:reverse')")
    @AuditLog(module = "销售", action = "红冲退货单")
    public Result<Void> reverseReturn(@PathVariable Long id,
                                      @RequestParam(required = false) String reason) {
        returnService.reverse(id, reason);
        return Result.ok();
    }

    @Operation(summary = "作废退货单")
    @PostMapping("/returns/{id}/cancel")
    @PreAuthorize("hasAuthority('sal:return')")
    @AuditLog(module = "销售", action = "作废退货单")
    public Result<Void> cancelReturn(@PathVariable Long id) {
        returnService.cancel(id);
        return Result.ok();
    }

    @Operation(summary = "删除退货单")
    @DeleteMapping("/returns/{id}")
    @PreAuthorize("hasAuthority('sal:return')")
    @AuditLog(module = "销售", action = "删除退货单")
    public Result<Void> deleteReturn(@PathVariable Long id) {
        returnService.delete(id);
        return Result.ok();
    }
}