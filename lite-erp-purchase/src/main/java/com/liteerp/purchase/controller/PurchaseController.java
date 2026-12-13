package com.liteerp.purchase.controller;

import com.liteerp.common.api.DocDateQuery;
import com.liteerp.common.api.PageResult;
import com.liteerp.common.api.Result;
import com.liteerp.framework.audit.AuditLog;
import com.liteerp.purchase.dto.PurchaseOrderDetail;
import com.liteerp.purchase.dto.PurchaseOrderRequest;
import com.liteerp.purchase.dto.PurchaseReceiptDetail;
import com.liteerp.purchase.dto.PurchaseReceiptRequest;
import com.liteerp.purchase.entity.PurOrder;
import com.liteerp.purchase.entity.PurReceipt;
import com.liteerp.purchase.entity.PurReturn;
import com.liteerp.purchase.service.PurchaseOrderService;
import com.liteerp.purchase.service.PurchaseReceiptService;
import com.liteerp.purchase.service.PurReturnService;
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
 * 采购接口。
 *
 * <p>查询不对权限码设限（登录即可看，主数据与单据是内部公共资料），
 * 写操作逐一绑定权限码：订单类 {@code pur:order}、入库类 {@code pur:receipt}、
 * 红冲单独一个 {@code pur:reverse}——红冲会反向动库存和应付，不该让每个能入库的人都做。</p>
 */
@Tag(name = "31-采购")
@RestController
@RequestMapping("/api/pur")
@RequiredArgsConstructor
public class PurchaseController {

    private final PurchaseOrderService orderService;
    private final PurchaseReceiptService receiptService;
    private final PurReturnService returnService;

    // ---------------- 采购订单 ----------------

    @Operation(summary = "采购订单分页")
    @GetMapping("/orders")
    public Result<PageResult<PurOrder>> orders(DocDateQuery query,
                                               @RequestParam(required = false) String status) {
        return Result.ok(orderService.page(query, status));
    }

    @Operation(summary = "采购订单详情")
    @GetMapping("/orders/{id}")
    public Result<PurchaseOrderDetail> orderDetail(@PathVariable Long id) {
        return Result.ok(orderService.detail(id));
    }

    @Operation(summary = "保存采购订单（草稿）")
    @PostMapping("/orders")
    @PreAuthorize("hasAuthority('pur:order')")
    @AuditLog(module = "采购", action = "保存采购订单")
    public Result<Long> saveOrder(@Valid @RequestBody PurchaseOrderRequest request) {
        return Result.ok(orderService.save(request));
    }

    @Operation(summary = "修改采购订单（仅草稿）")
    @PutMapping("/orders/{id}")
    @PreAuthorize("hasAuthority('pur:order')")
    @AuditLog(module = "采购", action = "修改采购订单")
    public Result<Long> updateOrder(@PathVariable Long id,
                                    @Valid @RequestBody PurchaseOrderRequest request) {
        request.setId(id);
        return Result.ok(orderService.save(request));
    }

    @Operation(summary = "提交采购订单（走审批流；未配流程则直接确认）")
    @PostMapping("/orders/{id}/confirm")
    @PreAuthorize("hasAuthority('pur:order')")
    @AuditLog(module = "采购", action = "提交采购订单")
    public Result<ApprovalResult> confirmOrder(@PathVariable Long id) {
        return Result.ok(orderService.submit(id));
    }

    @Operation(summary = "关闭采购订单")
    @PostMapping("/orders/{id}/close")
    @PreAuthorize("hasAuthority('pur:order')")
    @AuditLog(module = "采购", action = "关闭采购订单")
    public Result<Void> closeOrder(@PathVariable Long id) {
        orderService.close(id);
        return Result.ok();
    }

    @Operation(summary = "作废采购订单")
    @PostMapping("/orders/{id}/cancel")
    @PreAuthorize("hasAuthority('pur:order')")
    @AuditLog(module = "采购", action = "作废采购订单")
    public Result<Void> cancelOrder(@PathVariable Long id) {
        orderService.cancel(id);
        return Result.ok();
    }

    @Operation(summary = "删除采购订单")
    @DeleteMapping("/orders/{id}")
    @PreAuthorize("hasAuthority('pur:order')")
    @AuditLog(module = "采购", action = "删除采购订单")
    public Result<Void> deleteOrder(@PathVariable Long id) {
        orderService.delete(id);
        return Result.ok();
    }

    // ---------------- 采购入库 ----------------

    @Operation(summary = "入库单分页")
    @GetMapping("/receipts")
    public Result<PageResult<PurReceipt>> receipts(DocDateQuery query,
                                                   @RequestParam(required = false) String status) {
        return Result.ok(receiptService.page(query, status));
    }

    @Operation(summary = "入库单详情")
    @GetMapping("/receipts/{id}")
    public Result<PurchaseReceiptDetail> receiptDetail(@PathVariable Long id) {
        return Result.ok(receiptService.detail(id));
    }

    @Operation(summary = "保存入库单（草稿）")
    @PostMapping("/receipts")
    @PreAuthorize("hasAuthority('pur:receipt')")
    @AuditLog(module = "采购", action = "保存入库单")
    public Result<Long> saveReceipt(@Valid @RequestBody PurchaseReceiptRequest request) {
        return Result.ok(receiptService.save(request));
    }

    @Operation(summary = "修改采购入库单（仅草稿）")
    @PutMapping("/receipts/{id}")
    @PreAuthorize("hasAuthority('pur:receipt')")
    @AuditLog(module = "采购", action = "修改入库单")
    public Result<Long> updateReceipt(@PathVariable Long id,
                                      @Valid @RequestBody PurchaseReceiptRequest request) {
        request.setId(id);
        return Result.ok(receiptService.save(request));
    }

    @Operation(summary = "确认入库（联动库存与应付）")
    @PostMapping("/receipts/{id}/confirm")
    @PreAuthorize("hasAuthority('pur:receipt')")
    @AuditLog(module = "采购", action = "确认入库")
    public Result<Void> confirmReceipt(@PathVariable Long id) {
        receiptService.confirm(id);
        return Result.ok();
    }

    @Operation(summary = "红冲已确认的入库单（反向库存 + 作废应付）")
    @PostMapping("/receipts/{id}/reverse")
    @PreAuthorize("hasAuthority('pur:reverse')")
    @AuditLog(module = "采购", action = "红冲入库单")
    public Result<Void> reverseReceipt(@PathVariable Long id,
                                       @RequestParam(required = false) String reason) {
        receiptService.reverse(id, reason);
        return Result.ok();
    }

    @Operation(summary = "作废入库单")
    @PostMapping("/receipts/{id}/cancel")
    @PreAuthorize("hasAuthority('pur:receipt')")
    @AuditLog(module = "采购", action = "作废入库单")
    public Result<Void> cancelReceipt(@PathVariable Long id) {
        receiptService.cancel(id);
        return Result.ok();
    }

    @Operation(summary = "删除入库单")
    @DeleteMapping("/receipts/{id}")
    @PreAuthorize("hasAuthority('pur:receipt')")
    @AuditLog(module = "采购", action = "删除入库单")
    public Result<Void> deleteReceipt(@PathVariable Long id) {
        receiptService.delete(id);
        return Result.ok();
    }

    // ---------------- 采购退货 ----------------

    @Operation(summary = "退货单分页")
    @GetMapping("/returns")
    public Result<PageResult<PurReturn>> returns(DocDateQuery query,
                                                 @RequestParam(required = false) String status) {
        return Result.ok(returnService.page(query, status));
    }

    @Operation(summary = "退货单详情")
    @GetMapping("/returns/{id}")
    public Result<PurReturnService.ReturnDetail> returnDetail(@PathVariable Long id) {
        return Result.ok(returnService.detail(id));
    }

    @Operation(summary = "按原入库单生成退货草稿（带出可退数量）")
    @GetMapping("/returns/draft/{receiptId}")
    public Result<PurReturnService.ReturnDetail> returnDraft(@PathVariable Long receiptId) {
        return Result.ok(returnService.draftFromReceipt(receiptId));
    }

    @Operation(summary = "保存退货单（草稿）")
    @PostMapping("/returns")
    @PreAuthorize("hasAuthority('pur:return')")
    @AuditLog(module = "采购", action = "保存退货单")
    public Result<Long> saveReturn(@RequestBody PurReturnService.ReturnRequest request) {
        return Result.ok(returnService.save(request));
    }

    @Operation(summary = "修改采购退货单（仅草稿）")
    @PutMapping("/returns/{id}")
    @PreAuthorize("hasAuthority('pur:return')")
    @AuditLog(module = "采购", action = "修改退货单")
    public Result<Long> updateReturn(@PathVariable Long id,
                                     @RequestBody PurReturnService.ReturnRequest request) {
        request.setId(id);
        return Result.ok(returnService.save(request));
    }

    @Operation(summary = "确认退货（扣减库存 + 冲减应付）")
    @PostMapping("/returns/{id}/confirm")
    @PreAuthorize("hasAuthority('pur:return')")
    @AuditLog(module = "采购", action = "确认退货")
    public Result<Void> confirmReturn(@PathVariable Long id) {
        returnService.confirm(id);
        return Result.ok();
    }

    @Operation(summary = "红冲退货单")
    @PostMapping("/returns/{id}/reverse")
    @PreAuthorize("hasAuthority('pur:reverse')")
    @AuditLog(module = "采购", action = "红冲退货单")
    public Result<Void> reverseReturn(@PathVariable Long id,
                                      @RequestParam(required = false) String reason) {
        returnService.reverse(id, reason);
        return Result.ok();
    }

    @Operation(summary = "作废退货单")
    @PostMapping("/returns/{id}/cancel")
    @PreAuthorize("hasAuthority('pur:return')")
    @AuditLog(module = "采购", action = "作废退货单")
    public Result<Void> cancelReturn(@PathVariable Long id) {
        returnService.cancel(id);
        return Result.ok();
    }

    @Operation(summary = "删除退货单")
    @DeleteMapping("/returns/{id}")
    @PreAuthorize("hasAuthority('pur:return')")
    @AuditLog(module = "采购", action = "删除退货单")
    public Result<Void> deleteReturn(@PathVariable Long id) {
        returnService.delete(id);
        return Result.ok();
    }
}