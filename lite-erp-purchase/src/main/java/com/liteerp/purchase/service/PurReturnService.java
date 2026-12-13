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
import com.liteerp.finance.service.ArApService;
import com.liteerp.inventory.dto.StockChangeCommand;
import com.liteerp.inventory.service.InventoryService;
import com.liteerp.masterdata.entity.MdMaterial;
import com.liteerp.masterdata.mapper.MdMaterialMapper;
import com.liteerp.purchase.entity.PurReceipt;
import com.liteerp.purchase.entity.PurReceiptItem;
import com.liteerp.purchase.entity.PurReturn;
import com.liteerp.purchase.entity.PurReturnItem;
import com.liteerp.purchase.mapper.PurReceiptItemMapper;
import com.liteerp.purchase.mapper.PurReceiptMapper;
import com.liteerp.purchase.mapper.PurReturnItemMapper;
import com.liteerp.purchase.mapper.PurReturnMapper;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 采购退货服务。
 *
 * <p>为什么必须有独立单据而不是"红冲入库单"：红冲是把整张入库单当作没发生，
 * 而现实是收了 100 件、其中 2 件坏了退回去、其余 98 件照收。红冲做不到这个颗粒度。</p>
 *
 * <p>三条约束：</p>
 * <ol>
 *   <li>只能对"已确认"的入库单退货，草稿还没入过库，没什么可退；</li>
 *   <li>每个明细的累计退货量不得超过入库量，回写在 {@code pur_receipt_item.returned_qty}；</li>
 *   <li>退货按原入库批次退出，避免把 A 批的账记到 B 批头上。</li>
 * </ol>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PurReturnService {

    /** 列表可排序字段白名单：前端字段名 → 数据库列名 */
    private static final Map<String, String> SORTABLE = Map.of(
            "docNo", "doc_no",
            "returnDate", "return_date",
            "totalAmount", "total_amount");

    private final PurReturnMapper returnMapper;
    private final PurReturnItemMapper returnItemMapper;
    private final PurReceiptMapper receiptMapper;
    private final PurReceiptItemMapper receiptItemMapper;
    private final MdMaterialMapper materialMapper;
    private final InventoryService inventoryService;
    private final ArApService arApService;
    private final DocNoGenerator docNoGenerator;
    private final com.liteerp.common.plugin.PluginRegistry pluginRegistry;

    public PageResult<PurReturn> page(DocDateQuery query, String status) {
        QueryWrapper<PurReturn> wrapper = new QueryWrapper<>();
        if (StringUtils.hasText(status)) {
            wrapper.eq("status", status);
        }
        if (StringUtils.hasText(query.getKeyword())) {
            String kw = query.getKeyword().trim();
            wrapper.and(w -> w.like("doc_no", kw).or().like("supplier_name", kw).or().like("receipt_no", kw));
        }
        query.applyDateRange(wrapper, "return_date");
        Sorts.apply(wrapper, query, SORTABLE);
        wrapper.orderByDesc("return_date").orderByDesc("created_at");
        return PageResult.of(returnMapper.selectPage(new Page<>(query.getPage(), query.getSize()), wrapper));
    }

    public ReturnDetail detail(Long id) {
        PurReturn entity = returnMapper.selectById(id);
        if (entity == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "退货单不存在");
        }
        List<PurReturnItem> items = returnItemMapper.selectList(
                new QueryWrapper<PurReturnItem>().eq("return_id", id).orderByAsc("id"));
        return new ReturnDetail(entity, items);
    }

    /**
     * 按原入库单生成退货草稿：把可退数量直接带出来，用户只改数量。
     */
    public ReturnDetail draftFromReceipt(Long receiptId) {
        PurReceipt receipt = receiptMapper.selectById(receiptId);
        if (receipt == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "入库单不存在");
        }
        if (!DocStatus.CONFIRMED.name().equals(receipt.getStatus())) {
            throw BizException.of(ErrorCode.PUR_ORDER_STATUS_INVALID, "只有已确认的入库单可以退货");
        }
        List<PurReceiptItem> source = receiptItemMapper.selectList(
                new QueryWrapper<PurReceiptItem>().eq("receipt_id", receiptId).orderByAsc("id"));
        List<PurReturnItem> items = new ArrayList<>();
        for (PurReceiptItem origin : source) {
            BigDecimal can = nvl(origin.getQty()).subtract(nvl(origin.getReturnedQty()));
            if (can.signum() <= 0) {
                continue;
            }
            PurReturnItem item = new PurReturnItem();
            item.setReceiptItemId(origin.getId());
            item.setMaterialId(origin.getMaterialId());
            item.setMaterialCode(origin.getMaterialCode());
            item.setMaterialName(origin.getMaterialName());
            item.setUnitName(origin.getUnitName());
            item.setBatchNo(origin.getBatchNo());
            item.setPrice(origin.getPrice());
            item.setQty(can);
            item.setAmount(can.multiply(nvl(origin.getPrice())).setScale(2, RoundingMode.HALF_UP));
            MdMaterial material = materialMapper.selectById(origin.getMaterialId());
            item.setTaxRate(material == null ? BigDecimal.ZERO : nvl(material.getTaxRate()));
            items.add(item);
        }
        return new ReturnDetail(receipt, items);
    }

    @Transactional(rollbackFor = Exception.class)
    public Long save(ReturnRequest request) {
        PurReceipt receipt = receiptMapper.selectById(request.getReceiptId());
        if (receipt == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "入库单不存在");
        }
        if (!DocStatus.CONFIRMED.name().equals(receipt.getStatus())) {
            throw BizException.of(ErrorCode.PUR_ORDER_STATUS_INVALID, "只有已确认的入库单可以退货");
        }
        if (request.getItems() == null || request.getItems().isEmpty()) {
            throw BizException.of(ErrorCode.PARAM_ERROR, "请至少选择一行退货明细");
        }

        PurReturn entity;
        boolean isNew = request.getId() == null;
        if (isNew) {
            entity = new PurReturn();
            entity.setDocNo(docNoGenerator.next("CT", null));
            entity.setStatus(DocStatus.DRAFT.name());
        } else {
            entity = returnMapper.selectById(request.getId());
            if (entity == null || !DocStatus.DRAFT.name().equals(entity.getStatus())) {
                throw BizException.of(ErrorCode.PUR_ORDER_STATUS_INVALID, "退货单当前状态不允许修改");
            }
            returnItemMapper.delete(new QueryWrapper<PurReturnItem>().eq("return_id", entity.getId()));
        }

        entity.setReceiptId(receipt.getId());
        entity.setReceiptNo(receipt.getDocNo());
        entity.setSupplierId(receipt.getSupplierId());
        entity.setSupplierName(receipt.getSupplierName());
        entity.setWarehouseId(receipt.getWarehouseId());
        entity.setWarehouseName(receipt.getWarehouseName());
        entity.setReturnDate(request.getReturnDate() == null ? LocalDate.now() : request.getReturnDate());
        entity.setRemark(request.getRemark());

        BigDecimal total = BigDecimal.ZERO;
        BigDecimal totalExTax = BigDecimal.ZERO;
        List<PurReturnItem> items = new ArrayList<>();
        for (ReturnRequest.Item row : request.getItems()) {
            if (row.getQty() == null || row.getQty().signum() <= 0) {
                throw BizException.of(ErrorCode.PARAM_ERROR, "退货数量必须大于 0");
            }
            PurReceiptItem origin = receiptItemMapper.selectById(row.getReceiptItemId());
            if (origin == null) {
                throw BizException.of(ErrorCode.NOT_FOUND, "原入库明细不存在");
            }
            BigDecimal can = nvl(origin.getQty()).subtract(nvl(origin.getReturnedQty()));
            if (row.getQty().compareTo(can) > 0) {
                throw BizException.of(ErrorCode.PUR_RETURN_QTY_EXCEED,
                        String.format("%s 可退数量仅剩 %s", origin.getMaterialName(),
                                can.stripTrailingZeros().toPlainString()));
            }
            MdMaterial material = materialMapper.selectById(origin.getMaterialId());
            BigDecimal taxRate = material == null ? BigDecimal.ZERO : nvl(material.getTaxRate());

            PurReturnItem item = new PurReturnItem();
            item.setReturnId(entity.getId());
            item.setReceiptItemId(origin.getId());
            item.setMaterialId(origin.getMaterialId());
            item.setMaterialCode(origin.getMaterialCode());
            item.setMaterialName(origin.getMaterialName());
            item.setUnitName(origin.getUnitName());
            item.setBatchNo(StringUtils.hasText(row.getBatchNo()) ? row.getBatchNo() : origin.getBatchNo());
            item.setPrice(nvl(origin.getPrice()));
            item.setQty(row.getQty());
            item.setTaxRate(taxRate);
            BigDecimal amount = row.getQty().multiply(nvl(origin.getPrice())).setScale(2, RoundingMode.HALF_UP);
            item.setAmount(amount);
            total = total.add(amount);
            totalExTax = totalExTax.add(exTax(amount, taxRate));
            items.add(item);
        }

        entity.setTotalAmount(total);
        entity.setAmountExTax(totalExTax);
        entity.setTaxAmount(total.subtract(totalExTax));

        if (isNew) {
            returnMapper.insert(entity);
        } else {
            returnMapper.updateById(entity);
        }
        for (PurReturnItem item : items) {
            item.setReturnId(entity.getId());
            returnItemMapper.insert(item);
        }
        return entity.getId();
    }

    /**
     * 确认退货：扣库存（按原批次）→ 回写已退数量 → 生成红字应付。
     */
    @Transactional(rollbackFor = Exception.class)
    public void confirm(Long id) {
        PurReturn entity = returnMapper.selectById(id);
        if (entity == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "退货单不存在");
        }
        if (!DocStatus.DRAFT.name().equals(entity.getStatus())) {
            throw BizException.of(ErrorCode.PUR_ORDER_STATUS_INVALID, "只有草稿状态可确认退货");
        }
        List<PurReturnItem> items = returnItemMapper.selectList(
                new QueryWrapper<PurReturnItem>().eq("return_id", id));
        if (items.isEmpty()) {
            throw BizException.of(ErrorCode.PUR_ORDER_STATUS_INVALID, "退货单没有明细");
        }

        BigDecimal total = BigDecimal.ZERO;
        for (PurReturnItem item : items) {
            PurReceiptItem origin = receiptItemMapper.selectById(item.getReceiptItemId());
            if (origin == null) {
                throw BizException.of(ErrorCode.NOT_FOUND, "原入库明细不存在，无法退货");
            }
            BigDecimal returned = nvl(origin.getReturnedQty());
            origin.setReturnedQty(returned.add(item.getQty()));
            receiptItemMapper.updateById(origin);

            inventoryService.changeStock(StockChangeCommand.builder()
                    .bizType(BizType.PUR_RETURN)
                    .docNo(entity.getDocNo())
                    .warehouseId(entity.getWarehouseId())
                    .materialId(item.getMaterialId())
                    .qty(item.getQty())
                    .batchNo(item.getBatchNo())
                    .refType("PUR_RETURN")
                    .refId(entity.getId())
                    .remark("采购退货：" + entity.getDocNo())
                    .build());
            total = total.add(item.getAmount());
        }

        arApService.createCredit("AP", "SUPPLIER", entity.getSupplierId(), entity.getSupplierName(),
                "PUR_RETURN", entity.getId(), entity.getDocNo(), total, entity.getReturnDate(),
                "采购退货冲减应付");

        entity.setTotalAmount(total);
        entity.setStatus(DocStatus.CONFIRMED.name());
        entity.setConfirmedAt(LocalDateTime.now());
        returnMapper.updateById(entity);
        pluginRegistry.publishConfirmed(com.liteerp.common.plugin.DocumentEvent.of(
                "PUR_RETURN", entity.getDocNo(), entity.getId(), entity.getSupplierId(), total));
        log.info("采购退货完成 docNo={} 冲减应付={}", entity.getDocNo(), total);
    }

    /**
     * 红冲退货单：货退回仓库（按原批次回补），应付款的红字记录一并作废。
     */
    @Transactional(rollbackFor = Exception.class)
    public void reverse(Long id, String reason) {
        PurReturn entity = returnMapper.selectById(id);
        if (entity == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "退货单不存在");
        }
        if (DocStatus.REVERSED.name().equals(entity.getStatus())) {
            throw BizException.of(ErrorCode.DOC_ALREADY_REVERSED, "该退货单已红冲，不能重复操作");
        }
        if (!DocStatus.CONFIRMED.name().equals(entity.getStatus())) {
            throw BizException.of(ErrorCode.DOC_STATUS_NOT_REVERSIBLE,
                    "只有已确认的退货单可以红冲，当前状态：" + entity.getStatus());
        }

        arApService.reverseBySource("PUR_RETURN", id);

        List<PurReturnItem> items = returnItemMapper.selectList(
                new QueryWrapper<PurReturnItem>().eq("return_id", id));
        for (PurReturnItem item : items) {
            PurReceiptItem origin = receiptItemMapper.selectById(item.getReceiptItemId());
            if (origin != null) {
                BigDecimal after = nvl(origin.getReturnedQty()).subtract(item.getQty());
                origin.setReturnedQty(after.signum() < 0 ? BigDecimal.ZERO : after);
                receiptItemMapper.updateById(origin);
            }
            inventoryService.changeStock(StockChangeCommand.builder()
                    .bizType(BizType.PUR_RETURN_REVERSE)
                    .docNo(entity.getDocNo())
                    .warehouseId(entity.getWarehouseId())
                    .materialId(item.getMaterialId())
                    .qty(item.getQty())
                    .batchNo(item.getBatchNo())
                    .refType("PUR_RETURN")
                    .refId(entity.getId())
                    .remark("红冲采购退货：" + (reason == null ? "未填写原因" : reason))
                    .build());
        }

        entity.setStatus(DocStatus.REVERSED.name());
        entity.setReversedAt(LocalDateTime.now());
        entity.setReverseReason(reason);
        returnMapper.updateById(entity);
        log.info("采购退货红冲完成 docNo={}", entity.getDocNo());
    }

    @Transactional(rollbackFor = Exception.class)
    public void cancel(Long id) {
        PurReturn entity = returnMapper.selectById(id);
        if (entity == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "退货单不存在");
        }
        if (!DocStatus.DRAFT.name().equals(entity.getStatus())) {
            throw BizException.of(ErrorCode.PUR_ORDER_STATUS_INVALID, "只有草稿可以作废");
        }
        entity.setStatus(DocStatus.CANCELLED.name());
        returnMapper.updateById(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        PurReturn entity = returnMapper.selectById(id);
        if (entity == null) {
            return;
        }
        if (!DocStatus.DRAFT.name().equals(entity.getStatus())) {
            throw BizException.of(ErrorCode.PUR_ORDER_STATUS_INVALID, "只有草稿可以删除");
        }
        returnItemMapper.delete(new QueryWrapper<PurReturnItem>().eq("return_id", id));
        returnMapper.deleteById(id);
    }

    private BigDecimal exTax(BigDecimal amount, BigDecimal taxRate) {
        BigDecimal rate = nvl(taxRate).divide(new BigDecimal("100"), 6, RoundingMode.HALF_UP);
        return amount.divide(BigDecimal.ONE.add(rate), 2, RoundingMode.HALF_UP);
    }

    private BigDecimal nvl(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    /** 退货请求 */
    @Data
    public static class ReturnRequest {
        private Long id;
        private Long receiptId;
        private LocalDate returnDate;
        private String remark;
        private List<Item> items;

        @Data
        public static class Item {
            private Long receiptItemId;
            private BigDecimal qty;
            private String batchNo;
        }
    }

    /** 退货详情（新建时也用它，携带原单信息） */
    public record ReturnDetail(Object header, List<PurReturnItem> items) {
    }
}