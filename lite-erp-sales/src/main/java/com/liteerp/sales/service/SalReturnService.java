package com.liteerp.sales.service;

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
import com.liteerp.sales.entity.SalReturn;
import com.liteerp.sales.entity.SalReturnItem;
import com.liteerp.sales.entity.SalShipment;
import com.liteerp.sales.entity.SalShipmentItem;
import com.liteerp.sales.mapper.SalReturnItemMapper;
import com.liteerp.sales.mapper.SalReturnMapper;
import com.liteerp.sales.mapper.SalShipmentItemMapper;
import com.liteerp.sales.mapper.SalShipmentMapper;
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
 * 销售退货服务。
 *
 * <p>成本口径是本模块最要紧的一处：退货回补库存时用的单价，取自<b>原出库明细的实际成本</b>
 * （{@code costAmount / qty}），而不是当前移动加权平均。理由很简单——退货是撤销那一次出库，
 * 若按今天的均价回补，一次退货就会把当初那笔毛利算错，而且是永久错。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SalReturnService {

    /** 列表可排序字段白名单：前端字段名 → 数据库列名 */
    private static final Map<String, String> SORTABLE = Map.of(
            "docNo", "doc_no",
            "returnDate", "return_date",
            "totalAmount", "total_amount");

    private final SalReturnMapper returnMapper;
    private final SalReturnItemMapper returnItemMapper;
    private final SalShipmentMapper shipmentMapper;
    private final SalShipmentItemMapper shipmentItemMapper;
    private final MdMaterialMapper materialMapper;
    private final InventoryService inventoryService;
    private final ArApService arApService;
    private final DocNoGenerator docNoGenerator;
    private final com.liteerp.common.plugin.PluginRegistry pluginRegistry;

    public PageResult<SalReturn> page(DocDateQuery query, String status) {
        QueryWrapper<SalReturn> wrapper = new QueryWrapper<>();
        if (StringUtils.hasText(status)) {
            wrapper.eq("status", status);
        }
        if (StringUtils.hasText(query.getKeyword())) {
            String kw = query.getKeyword().trim();
            wrapper.and(w -> w.like("doc_no", kw).or().like("customer_name", kw).or().like("shipment_no", kw));
        }
        query.applyDateRange(wrapper, "return_date");
        Sorts.apply(wrapper, query, SORTABLE);
        wrapper.orderByDesc("return_date").orderByDesc("created_at");
        return PageResult.of(returnMapper.selectPage(new Page<>(query.getPage(), query.getSize()), wrapper));
    }

    public ReturnDetail detail(Long id) {
        SalReturn entity = returnMapper.selectById(id);
        if (entity == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "退货单不存在");
        }
        List<SalReturnItem> items = returnItemMapper.selectList(
                new QueryWrapper<SalReturnItem>().eq("return_id", id).orderByAsc("id"));
        return new ReturnDetail(entity, items);
    }

    public ReturnDetail draftFromShipment(Long shipmentId) {
        SalShipment shipment = shipmentMapper.selectById(shipmentId);
        if (shipment == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "出库单不存在");
        }
        if (!DocStatus.CONFIRMED.name().equals(shipment.getStatus())) {
            throw BizException.of(ErrorCode.SAL_ORDER_STATUS_INVALID, "只有已确认的出库单可以退货");
        }
        List<SalShipmentItem> source = shipmentItemMapper.selectList(
                new QueryWrapper<SalShipmentItem>().eq("shipment_id", shipmentId).orderByAsc("id"));
        List<SalReturnItem> items = new ArrayList<>();
        for (SalShipmentItem origin : source) {
            BigDecimal can = nvl(origin.getQty()).subtract(nvl(origin.getReturnedQty()));
            if (can.signum() <= 0) {
                continue;
            }
            SalReturnItem item = new SalReturnItem();
            item.setShipmentItemId(origin.getId());
            item.setMaterialId(origin.getMaterialId());
            item.setMaterialCode(origin.getMaterialCode());
            item.setMaterialName(origin.getMaterialName());
            item.setUnitName(origin.getUnitName());
            item.setBatchNo(origin.getBatchNo());
            item.setPrice(origin.getPrice());
            item.setQty(can);
            item.setAmount(can.multiply(nvl(origin.getPrice())).setScale(2, RoundingMode.HALF_UP));
            BigDecimal costPrice = unitCostOf(origin);
            item.setCostPrice(costPrice);
            item.setCostAmount(can.multiply(costPrice).setScale(2, RoundingMode.HALF_UP));
            MdMaterial material = materialMapper.selectById(origin.getMaterialId());
            item.setTaxRate(material == null ? BigDecimal.ZERO : nvl(material.getTaxRate()));
            items.add(item);
        }
        return new ReturnDetail(shipment, items);
    }

    @Transactional(rollbackFor = Exception.class)
    public Long save(ReturnRequest request) {
        SalShipment shipment = shipmentMapper.selectById(request.getShipmentId());
        if (shipment == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "出库单不存在");
        }
        if (!DocStatus.CONFIRMED.name().equals(shipment.getStatus())) {
            throw BizException.of(ErrorCode.SAL_ORDER_STATUS_INVALID, "只有已确认的出库单可以退货");
        }
        if (request.getItems() == null || request.getItems().isEmpty()) {
            throw BizException.of(ErrorCode.PARAM_ERROR, "请至少选择一行退货明细");
        }

        SalReturn entity;
        boolean isNew = request.getId() == null;
        if (isNew) {
            entity = new SalReturn();
            entity.setDocNo(docNoGenerator.next("XT", null));
            entity.setStatus(DocStatus.DRAFT.name());
        } else {
            entity = returnMapper.selectById(request.getId());
            if (entity == null || !DocStatus.DRAFT.name().equals(entity.getStatus())) {
                throw BizException.of(ErrorCode.SAL_ORDER_STATUS_INVALID, "退货单当前状态不允许修改");
            }
            returnItemMapper.delete(new QueryWrapper<SalReturnItem>().eq("return_id", entity.getId()));
        }

        entity.setShipmentId(shipment.getId());
        entity.setShipmentNo(shipment.getDocNo());
        entity.setCustomerId(shipment.getCustomerId());
        entity.setCustomerName(shipment.getCustomerName());
        entity.setWarehouseId(shipment.getWarehouseId());
        entity.setWarehouseName(shipment.getWarehouseName());
        entity.setReturnDate(request.getReturnDate() == null ? LocalDate.now() : request.getReturnDate());
        entity.setRemark(request.getRemark());

        BigDecimal total = BigDecimal.ZERO;
        BigDecimal totalExTax = BigDecimal.ZERO;
        BigDecimal totalCost = BigDecimal.ZERO;
        List<SalReturnItem> items = new ArrayList<>();
        for (ReturnRequest.Item row : request.getItems()) {
            if (row.getQty() == null || row.getQty().signum() <= 0) {
                throw BizException.of(ErrorCode.PARAM_ERROR, "退货数量必须大于 0");
            }
            SalShipmentItem origin = shipmentItemMapper.selectById(row.getShipmentItemId());
            if (origin == null) {
                throw BizException.of(ErrorCode.NOT_FOUND, "原出库明细不存在");
            }
            BigDecimal can = nvl(origin.getQty()).subtract(nvl(origin.getReturnedQty()));
            if (row.getQty().compareTo(can) > 0) {
                throw BizException.of(ErrorCode.SAL_RETURN_QTY_EXCEED,
                        String.format("%s 可退数量仅剩 %s", origin.getMaterialName(),
                                can.stripTrailingZeros().toPlainString()));
            }
            MdMaterial material = materialMapper.selectById(origin.getMaterialId());
            BigDecimal taxRate = material == null ? BigDecimal.ZERO : nvl(material.getTaxRate());
            BigDecimal costPrice = unitCostOf(origin);

            SalReturnItem item = new SalReturnItem();
            item.setReturnId(entity.getId());
            item.setShipmentItemId(origin.getId());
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
            item.setCostPrice(costPrice);
            item.setCostAmount(row.getQty().multiply(costPrice).setScale(2, RoundingMode.HALF_UP));
            total = total.add(amount);
            totalCost = totalCost.add(item.getCostAmount());
            totalExTax = totalExTax.add(exTax(amount, taxRate));
            items.add(item);
        }

        entity.setTotalAmount(total);
        entity.setCostAmount(totalCost);
        entity.setAmountExTax(totalExTax);
        entity.setTaxAmount(total.subtract(totalExTax));

        if (isNew) {
            returnMapper.insert(entity);
        } else {
            returnMapper.updateById(entity);
        }
        for (SalReturnItem item : items) {
            item.setReturnId(entity.getId());
            returnItemMapper.insert(item);
        }
        return entity.getId();
    }

    /**
     * 确认退货：按原成本回补库存（同一批次）→ 回写已退数量 → 生成红字应收。
     */
    @Transactional(rollbackFor = Exception.class)
    public void confirm(Long id) {
        SalReturn entity = returnMapper.selectById(id);
        if (entity == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "退货单不存在");
        }
        if (!DocStatus.DRAFT.name().equals(entity.getStatus())) {
            throw BizException.of(ErrorCode.SAL_ORDER_STATUS_INVALID, "只有草稿状态可确认退货");
        }
        List<SalReturnItem> items = returnItemMapper.selectList(
                new QueryWrapper<SalReturnItem>().eq("return_id", id));
        if (items.isEmpty()) {
            throw BizException.of(ErrorCode.SAL_ORDER_STATUS_INVALID, "退货单没有明细");
        }

        BigDecimal total = BigDecimal.ZERO;
        BigDecimal totalCost = BigDecimal.ZERO;
        for (SalReturnItem item : items) {
            SalShipmentItem origin = shipmentItemMapper.selectById(item.getShipmentItemId());
            if (origin == null) {
                throw BizException.of(ErrorCode.NOT_FOUND, "原出库明细不存在，无法退货");
            }
            BigDecimal returned = nvl(origin.getReturnedQty());
            origin.setReturnedQty(returned.add(item.getQty()));
            shipmentItemMapper.updateById(origin);

            inventoryService.changeStock(StockChangeCommand.builder()
                    .bizType(BizType.SAL_RETURN)
                    .docNo(entity.getDocNo())
                    .warehouseId(entity.getWarehouseId())
                    .materialId(item.getMaterialId())
                    .qty(item.getQty())
                    .unitCost(nvl(item.getCostPrice()))
                    .batchNo(item.getBatchNo())
                    .refType("SAL_RETURN")
                    .refId(entity.getId())
                    .remark("销售退货：" + entity.getDocNo())
                    .build());
            total = total.add(item.getAmount());
            totalCost = totalCost.add(item.getCostAmount());
        }

        arApService.createCredit("AR", "CUSTOMER", entity.getCustomerId(), entity.getCustomerName(),
                "SAL_RETURN", entity.getId(), entity.getDocNo(), total, entity.getReturnDate(),
                "销售退货冲减应收");

        entity.setTotalAmount(total);
        entity.setCostAmount(totalCost);
        entity.setStatus(DocStatus.CONFIRMED.name());
        entity.setConfirmedAt(LocalDateTime.now());
        returnMapper.updateById(entity);
        pluginRegistry.publishConfirmed(com.liteerp.common.plugin.DocumentEvent.of(
                "SAL_RETURN", entity.getDocNo(), entity.getId(), entity.getCustomerId(), total));
        log.info("销售退货完成 docNo={} 冲减应收={} 回补成本={}", entity.getDocNo(), total, totalCost);
    }

    @Transactional(rollbackFor = Exception.class)
    public void reverse(Long id, String reason) {
        SalReturn entity = returnMapper.selectById(id);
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

        arApService.reverseBySource("SAL_RETURN", id);

        List<SalReturnItem> items = returnItemMapper.selectList(
                new QueryWrapper<SalReturnItem>().eq("return_id", id));
        for (SalReturnItem item : items) {
            SalShipmentItem origin = shipmentItemMapper.selectById(item.getShipmentItemId());
            if (origin != null) {
                BigDecimal after = nvl(origin.getReturnedQty()).subtract(item.getQty());
                origin.setReturnedQty(after.signum() < 0 ? BigDecimal.ZERO : after);
                shipmentItemMapper.updateById(origin);
            }
            inventoryService.changeStock(StockChangeCommand.builder()
                    .bizType(BizType.SAL_RETURN_REVERSE)
                    .docNo(entity.getDocNo())
                    .warehouseId(entity.getWarehouseId())
                    .materialId(item.getMaterialId())
                    .qty(item.getQty())
                    .batchNo(item.getBatchNo())
                    .refType("SAL_RETURN")
                    .refId(entity.getId())
                    .remark("红冲销售退货：" + (reason == null ? "未填写原因" : reason))
                    .build());
        }

        entity.setStatus(DocStatus.REVERSED.name());
        entity.setReversedAt(LocalDateTime.now());
        entity.setReverseReason(reason);
        returnMapper.updateById(entity);
        log.info("销售退货红冲完成 docNo={}", entity.getDocNo());
    }

    @Transactional(rollbackFor = Exception.class)
    public void cancel(Long id) {
        SalReturn entity = returnMapper.selectById(id);
        if (entity == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "退货单不存在");
        }
        if (!DocStatus.DRAFT.name().equals(entity.getStatus())) {
            throw BizException.of(ErrorCode.SAL_ORDER_STATUS_INVALID, "只有草稿可以作废");
        }
        entity.setStatus(DocStatus.CANCELLED.name());
        returnMapper.updateById(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        SalReturn entity = returnMapper.selectById(id);
        if (entity == null) {
            return;
        }
        if (!DocStatus.DRAFT.name().equals(entity.getStatus())) {
            throw BizException.of(ErrorCode.SAL_ORDER_STATUS_INVALID, "只有草稿可以删除");
        }
        returnItemMapper.delete(new QueryWrapper<SalReturnItem>().eq("return_id", id));
        returnMapper.deleteById(id);
    }

    /**
     * 原出库明细的单位成本。老数据可能只存了总额，退化为 amount/qty 反算。
     */
    private BigDecimal unitCostOf(SalShipmentItem origin) {
        BigDecimal qty = nvl(origin.getQty());
        if (qty.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        return nvl(origin.getCostAmount()).divide(qty, 4, RoundingMode.HALF_UP);
    }

    private BigDecimal exTax(BigDecimal amount, BigDecimal taxRate) {
        BigDecimal rate = nvl(taxRate).divide(new BigDecimal("100"), 6, RoundingMode.HALF_UP);
        return amount.divide(BigDecimal.ONE.add(rate), 2, RoundingMode.HALF_UP);
    }

    private BigDecimal nvl(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    @Data
    public static class ReturnRequest {
        private Long id;
        private Long shipmentId;
        private LocalDate returnDate;
        private String remark;
        private List<Item> items;

        @Data
        public static class Item {
            private Long shipmentItemId;
            private BigDecimal qty;
            private String batchNo;
        }
    }

    public record ReturnDetail(Object header, List<SalReturnItem> items) {
    }
}