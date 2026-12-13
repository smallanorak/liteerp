package com.liteerp.purchase.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.liteerp.common.api.DocDateQuery;
import com.liteerp.common.api.PageResult;
import com.liteerp.common.enums.BizType;
import com.liteerp.common.enums.DocStatus;
import com.liteerp.common.exception.BizException;
import com.liteerp.common.exception.ErrorCode;
import com.liteerp.common.util.DocNoGenerator;
import com.liteerp.common.util.Sorts;
import com.liteerp.common.util.Units;
import com.liteerp.finance.service.ArApService;
import com.liteerp.inventory.dto.StockChangeCommand;
import com.liteerp.inventory.service.InventoryService;
import com.liteerp.masterdata.entity.MdMaterial;
import com.liteerp.masterdata.entity.MdWarehouse;
import com.liteerp.masterdata.mapper.MdMaterialMapper;
import com.liteerp.masterdata.mapper.MdWarehouseMapper;
import com.liteerp.purchase.dto.PurchaseReceiptDetail;
import com.liteerp.purchase.dto.PurchaseReceiptRequest;
import com.liteerp.purchase.entity.PurOrder;
import com.liteerp.purchase.entity.PurOrderItem;
import com.liteerp.purchase.entity.PurReceipt;
import com.liteerp.purchase.entity.PurReceiptItem;
import com.liteerp.purchase.mapper.PurOrderItemMapper;
import com.liteerp.purchase.mapper.PurOrderMapper;
import com.liteerp.purchase.mapper.PurReceiptItemMapper;
import com.liteerp.purchase.mapper.PurReceiptMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 采购入库服务。
 *
 * <p>确认入库是一次"跨域事务"：同时改库存、改订单执行进度、生成应付。
 * 三者要么全成功要么全失败，因此整个方法一个事务，库存变动统一走 InventoryService。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PurchaseReceiptService {

    /** 列表可排序字段白名单：前端字段名 → 数据库列名 */
    private static final Map<String, String> SORTABLE = Map.of(
            "docNo", "doc_no",
            "receiptDate", "receipt_date",
            "totalAmount", "total_amount");

    private final PurReceiptMapper receiptMapper;
    private final PurReceiptItemMapper receiptItemMapper;
    private final PurOrderMapper orderMapper;
    private final PurOrderItemMapper orderItemMapper;
    private final MdMaterialMapper materialMapper;
    private final MdWarehouseMapper warehouseMapper;
    private final InventoryService inventoryService;
    private final ArApService arApService;
    private final DocNoGenerator docNoGenerator;
    /** 插件回调在事务内触发：插件异常被吞掉，不会回滚已过账的单据 */
    private final com.liteerp.common.plugin.PluginRegistry pluginRegistry;

    public PageResult<PurReceipt> page(DocDateQuery query, String status) {
        QueryWrapper<PurReceipt> wrapper = new QueryWrapper<>();
        if (StringUtils.hasText(status)) {
            wrapper.eq("status", status);
        }
        if (StringUtils.hasText(query.getKeyword())) {
            String kw = query.getKeyword().trim();
            wrapper.and(w -> w.like("doc_no", kw).or().like("supplier_name", kw).or().like("order_no", kw));
        }
        query.applyDateRange(wrapper, "receipt_date");
        Sorts.apply(wrapper, query, SORTABLE);
        wrapper.orderByDesc("receipt_date").orderByDesc("created_at");
        return PageResult.of(receiptMapper.selectPage(new Page<>(query.getPage(), query.getSize()), wrapper));
    }

    public PurchaseReceiptDetail detail(Long id) {
        PurReceipt receipt = receiptMapper.selectById(id);
        if (receipt == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "入库单不存在");
        }
        List<PurReceiptItem> items = receiptItemMapper.selectList(
                new QueryWrapper<PurReceiptItem>().eq("receipt_id", id).orderByAsc("id"));
        return new PurchaseReceiptDetail(receipt, items);
    }

    @Transactional(rollbackFor = Exception.class)
    public Long save(PurchaseReceiptRequest request) {
        PurOrder order = orderMapper.selectById(request.getOrderId());
        if (order == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "采购订单不存在");
        }
        if (!DocStatus.CONFIRMED.name().equals(order.getStatus())
                && !DocStatus.CLOSED.name().equals(order.getStatus())) {
            throw BizException.of(ErrorCode.PUR_ORDER_STATUS_INVALID, "只有已确认的采购订单可以入库");
        }
        MdWarehouse warehouse = warehouseMapper.selectById(request.getWarehouseId());
        if (warehouse == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "仓库不存在");
        }

        PurReceipt receipt;
        boolean isNew = request.getId() == null;
        if (isNew) {
            receipt = new PurReceipt();
            receipt.setDocNo(docNoGenerator.next("RK", null));
            receipt.setStatus(DocStatus.DRAFT.name());
        } else {
            receipt = receiptMapper.selectById(request.getId());
            if (receipt == null || !DocStatus.DRAFT.name().equals(receipt.getStatus())) {
                throw BizException.of(ErrorCode.PUR_ORDER_STATUS_INVALID, "入库单当前状态不允许修改");
            }
            receiptItemMapper.delete(new QueryWrapper<PurReceiptItem>().eq("receipt_id", receipt.getId()));
        }

        receipt.setOrderId(order.getId());
        receipt.setOrderNo(order.getDocNo());
        receipt.setSupplierId(order.getSupplierId());
        receipt.setSupplierName(order.getSupplierName());
        receipt.setWarehouseId(warehouse.getId());
        receipt.setWarehouseName(warehouse.getName());
        receipt.setReceiptDate(request.getReceiptDate() == null ? LocalDate.now() : request.getReceiptDate());
        receipt.setRemark(request.getRemark());

        BigDecimal total = BigDecimal.ZERO;
        List<PurReceiptItem> items = new java.util.ArrayList<>();
        for (PurchaseReceiptRequest.Item row : request.getItems()) {
            if (row.getQty() == null || row.getQty().signum() <= 0) {
                throw BizException.of(ErrorCode.PARAM_ERROR, "入库数量必须大于 0");
            }
            MdMaterial material = materialMapper.selectById(row.getMaterialId());
            if (material == null) {
                throw BizException.of(ErrorCode.NOT_FOUND, "物料不存在");
            }
            PurReceiptItem item = new PurReceiptItem();
            item.setReceiptId(receipt.getId());
            item.setOrderItemId(row.getOrderItemId());
            item.setMaterialId(material.getId());
            item.setMaterialCode(material.getCode());
            item.setMaterialName(material.getName());
            item.setUnitName(material.getUnitName());
            // 多单位：录入可以按副单位，落库折算成主单位
            BigDecimal rate = Units.rate(row.getUnit(), material.getUnitName(),
                    material.getAuxUnitName(), material.getAuxRate());
            item.setInputUnit(row.getUnit() != null && !row.getUnit().isBlank()
                    ? row.getUnit() : material.getUnitName());
            item.setInputQty(row.getQty());
            item.setInputRate(rate);
            item.setQty(Units.toMainQty(row.getQty(), rate));
            item.setPrice(Units.toMainPrice(row.getPrice(), rate));
            item.setBatchNo(row.getBatchNo());
            item.setProductionDate(row.getProductionDate());
            item.setExpiryDate(row.getExpiryDate());
            item.setAmount(row.getQty().multiply(row.getPrice()).setScale(2, RoundingMode.HALF_UP));
            items.add(item);
            total = total.add(item.getAmount());
        }
        receipt.setTotalAmount(total);

        if (isNew) {
            receiptMapper.insert(receipt);
        } else {
            receiptMapper.updateById(receipt);
        }
        for (PurReceiptItem item : items) {
            item.setReceiptId(receipt.getId());
            receiptItemMapper.insert(item);
        }
        return receipt.getId();
    }

    /**
     * 确认入库：库存增加 → 订单执行进度回写 → 生成应付。
     */
    @Transactional(rollbackFor = Exception.class)
    public void confirm(Long id) {
        PurReceipt receipt = receiptMapper.selectById(id);
        if (receipt == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "入库单不存在");
        }
        if (!DocStatus.DRAFT.name().equals(receipt.getStatus())) {
            throw BizException.of(ErrorCode.PUR_ORDER_STATUS_INVALID, "只有草稿状态可确认入库");
        }
        List<PurReceiptItem> items = receiptItemMapper.selectList(
                new QueryWrapper<PurReceiptItem>().eq("receipt_id", id));
        if (items.isEmpty()) {
            throw BizException.of(ErrorCode.PUR_ORDER_STATUS_INVALID, "入库单没有明细");
        }

        BigDecimal total = BigDecimal.ZERO;
        BigDecimal totalExTax = BigDecimal.ZERO;
        for (PurReceiptItem item : items) {
            if (item.getOrderItemId() != null) {
                PurOrderItem orderItem = orderItemMapper.selectForUpdate(item.getOrderItemId());
                if (orderItem != null) {
                    BigDecimal received = orderItem.getReceivedQty() == null
                            ? BigDecimal.ZERO : orderItem.getReceivedQty();
                    BigDecimal canReceive = orderItem.getQty().subtract(received);
                    if (item.getQty().compareTo(canReceive) > 0) {
                        throw BizException.of(ErrorCode.PUR_RECEIPT_QTY_EXCEED,
                                String.format("%s 可入库数量仅剩 %s", orderItem.getMaterialName(),
                                        canReceive.stripTrailingZeros().toPlainString()));
                    }
                    orderItem.setReceivedQty(received.add(item.getQty()));
                    orderItemMapper.updateById(orderItem);
                }
            }

            inventoryService.changeStock(StockChangeCommand.builder()
                    .bizType(BizType.PUR_RECEIPT)
                    .docNo(receipt.getDocNo())
                    .warehouseId(receipt.getWarehouseId())
                    .materialId(item.getMaterialId())
                    .qty(item.getQty())
                    .unitCost(item.getPrice())
                    .batchNo(item.getBatchNo())
                    .productionDate(item.getProductionDate())
                    .expiryDate(item.getExpiryDate())
                    .refType("PUR_RECEIPT")
                    .refId(receipt.getId())
                    .build());
            total = total.add(item.getAmount());
            MdMaterial material = materialMapper.selectById(item.getMaterialId());
            totalExTax = totalExTax.add(exTax(item.getAmount(),
                    material == null ? BigDecimal.ZERO : material.getTaxRate()));
        }

        BigDecimal taxAmount = total.subtract(totalExTax);
        arApService.create("AP", "SUPPLIER", receipt.getSupplierId(), receipt.getSupplierName(),
                "PUR_RECEIPT", receipt.getId(), receipt.getDocNo(), total, receipt.getReceiptDate(),
                "采购入库自动挂账", totalExTax, taxAmount, true);

        receipt.setTotalAmount(total);
        receipt.setAmountExTax(totalExTax);
        receipt.setTaxAmount(taxAmount);
        receipt.setStatus(DocStatus.CONFIRMED.name());
        receipt.setConfirmedAt(LocalDateTime.now());
        receiptMapper.updateById(receipt);

        refreshOrderStatus(receipt.getOrderId());
        pluginRegistry.publishConfirmed(com.liteerp.common.plugin.DocumentEvent.of(
                "PUR_RECEIPT", receipt.getDocNo(), receipt.getId(),
                receipt.getSupplierId(), total));
        log.info("采购入库完成 docNo={} 应付金额={}", receipt.getDocNo(), total);
    }

    @Transactional(rollbackFor = Exception.class)
    public void cancel(Long id) {
        PurReceipt receipt = receiptMapper.selectById(id);
        if (receipt == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "入库单不存在");
        }
        if (!DocStatus.DRAFT.name().equals(receipt.getStatus())) {
            throw BizException.of(ErrorCode.PUR_ORDER_STATUS_INVALID,
                    "已确认的入库单需先做红字回冲，不能直接作废");
        }
        receipt.setStatus(DocStatus.CANCELLED.name());
        receiptMapper.updateById(receipt);
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        PurReceipt receipt = receiptMapper.selectById(id);
        if (receipt == null) {
            return;
        }
        if (!DocStatus.DRAFT.name().equals(receipt.getStatus())) {
            throw BizException.of(ErrorCode.PUR_ORDER_STATUS_INVALID, "只有草稿可以删除");
        }
        receiptItemMapper.delete(new QueryWrapper<PurReceiptItem>().eq("receipt_id", id));
        receiptMapper.deleteById(id);
    }

    /**
     * 红冲已确认的入库单（退货/录错）。
     *
     * <p>一次事务内做四件事：反向扣库存 → 回退订单执行进度 → 作废应付台账 → 单据置 REVERSED。
     * 任何一步失败整体回滚，不留"库存退了但应付还挂着"的中间态。</p>
     *
     * <p>前置约束：应付必须完全未核销。已核销说明钱已经付出去或收回，
     * 必须先把收付款单反核销，否则红冲后账与钱对不上。</p>
     */
    @Transactional(rollbackFor = Exception.class)
    public void reverse(Long id, String reason) {
        PurReceipt receipt = receiptMapper.selectById(id);
        if (receipt == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "入库单不存在");
        }
        if (DocStatus.REVERSED.name().equals(receipt.getStatus())) {
            throw BizException.of(ErrorCode.DOC_ALREADY_REVERSED, "该入库单已红冲，不能重复操作");
        }
        if (!DocStatus.CONFIRMED.name().equals(receipt.getStatus())) {
            throw BizException.of(ErrorCode.DOC_STATUS_NOT_REVERSIBLE,
                    "只有已确认的入库单可以红冲，当前状态：" + receipt.getStatus());
        }

        // 先校验往来账是否可冲，避免做完一堆库存操作才发现被核销卡住
        arApService.reverseBySource("PUR_RECEIPT", id);

        List<PurReceiptItem> items = receiptItemMapper.selectList(
                new QueryWrapper<PurReceiptItem>().eq("receipt_id", id));
        for (PurReceiptItem item : items) {
            if (item.getOrderItemId() != null) {
                PurOrderItem orderItem = orderItemMapper.selectForUpdate(item.getOrderItemId());
                if (orderItem != null) {
                    BigDecimal received = nvl(orderItem.getReceivedQty());
                    BigDecimal after = received.subtract(item.getQty());
                    orderItem.setReceivedQty(after.signum() < 0 ? BigDecimal.ZERO : after);
                    orderItemMapper.updateById(orderItem);
                }
            }
            // 反向出库：库存不足会抛 STOCK_NOT_ENOUGH，说明货已经卖掉/领用了，不允许红冲
            inventoryService.changeStock(StockChangeCommand.builder()
                    .bizType(BizType.PUR_RECEIPT_REVERSE)
                    .docNo(receipt.getDocNo())
                    .warehouseId(receipt.getWarehouseId())
                    .materialId(item.getMaterialId())
                    .qty(item.getQty())
                    .batchNo(item.getBatchNo())
                    .refType("PUR_RECEIPT")
                    .refId(receipt.getId())
                    .remark("红冲入库：" + (reason == null ? "未填写原因" : reason))
                    .build());
        }

        receipt.setStatus(DocStatus.REVERSED.name());
        receipt.setReversedAt(LocalDateTime.now());
        receipt.setReverseReason(reason);
        receiptMapper.updateById(receipt);

        rollbackOrderStatus(receipt.getOrderId());
        log.info("采购入库红冲完成 docNo={} 原因={}", receipt.getDocNo(), reason);
    }

    /**
     * 红冲后把"已关闭"的订单退回"已确认"，否则订单会被错误地标记为执行完毕。
     */
    private void rollbackOrderStatus(Long orderId) {
        if (orderId == null) {
            return;
        }
        PurOrder order = orderMapper.selectById(orderId);
        if (order == null || !DocStatus.CLOSED.name().equals(order.getStatus())) {
            return;
        }
        order.setStatus(DocStatus.CONFIRMED.name());
        orderMapper.updateById(order);
    }

    private BigDecimal nvl(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    /** 按税率把含税金额拆出不含税金额。税率 0 或空时全额视为不含税。 */
    private BigDecimal exTax(BigDecimal amount, BigDecimal taxRate) {
        if (amount == null || taxRate == null || taxRate.signum() == 0) {
            return nvl(amount);
        }
        BigDecimal rate = taxRate.divide(new BigDecimal("100"), 6, RoundingMode.HALF_UP);
        return amount.divide(BigDecimal.ONE.add(rate), 2, RoundingMode.HALF_UP);
    }

    /**
     * 订单全部入库后自动关闭。
     */
    private void refreshOrderStatus(Long orderId) {
        if (orderId == null) {
            return;
        }
        PurOrder order = orderMapper.selectById(orderId);
        if (order == null || !DocStatus.CONFIRMED.name().equals(order.getStatus())) {
            return;
        }
        BigDecimal totalQty = orderItemMapper.sumQty(orderId);
        BigDecimal received = orderItemMapper.sumReceivedQty(orderId);
        if (totalQty != null && received != null && totalQty.signum() > 0
                && received.compareTo(totalQty) >= 0) {
            order.setStatus(DocStatus.CLOSED.name());
            orderMapper.updateById(order);
        }
    }
}