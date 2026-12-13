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
import com.liteerp.common.util.Units;
import com.liteerp.finance.service.ArApService;
import com.liteerp.inventory.dto.StockChangeCommand;
import com.liteerp.inventory.dto.StockChangeResult;
import com.liteerp.inventory.service.InventoryService;
import com.liteerp.masterdata.entity.MdMaterial;
import com.liteerp.masterdata.entity.MdWarehouse;
import com.liteerp.masterdata.mapper.MdMaterialMapper;
import com.liteerp.masterdata.mapper.MdWarehouseMapper;
import com.liteerp.sales.dto.SalesShipmentDetail;
import com.liteerp.sales.dto.SalesShipmentRequest;
import com.liteerp.sales.entity.SalOrder;
import com.liteerp.sales.entity.SalOrderItem;
import com.liteerp.sales.entity.SalShipment;
import com.liteerp.sales.entity.SalShipmentItem;
import com.liteerp.sales.mapper.SalOrderItemMapper;
import com.liteerp.sales.mapper.SalOrderMapper;
import com.liteerp.sales.mapper.SalShipmentItemMapper;
import com.liteerp.sales.mapper.SalShipmentMapper;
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
 * 销售出库服务。确认出库 = 扣库存（结转成本）+ 回写订单 + 生成应收。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SalesShipmentService {

    /** 列表可排序字段白名单：前端字段名 → 数据库列名 */
    private static final Map<String, String> SORTABLE = Map.of(
            "docNo", "doc_no",
            "shipmentDate", "shipment_date",
            "totalAmount", "total_amount");

    private final SalShipmentMapper shipmentMapper;
    private final SalShipmentItemMapper shipmentItemMapper;
    private final SalOrderMapper orderMapper;
    private final SalOrderItemMapper orderItemMapper;
    private final MdMaterialMapper materialMapper;
    private final MdWarehouseMapper warehouseMapper;
    private final InventoryService inventoryService;
    private final ArApService arApService;
    private final DocNoGenerator docNoGenerator;
    private final com.liteerp.common.plugin.PluginRegistry pluginRegistry;

    public PageResult<SalShipment> page(DocDateQuery query, String status) {
        QueryWrapper<SalShipment> wrapper = new QueryWrapper<>();
        if (StringUtils.hasText(status)) {
            wrapper.eq("status", status);
        }
        if (StringUtils.hasText(query.getKeyword())) {
            String kw = query.getKeyword().trim();
            wrapper.and(w -> w.like("doc_no", kw).or().like("customer_name", kw).or().like("order_no", kw));
        }
        query.applyDateRange(wrapper, "shipment_date");
        Sorts.apply(wrapper, query, SORTABLE);
        wrapper.orderByDesc("shipment_date").orderByDesc("created_at");
        return PageResult.of(shipmentMapper.selectPage(new Page<>(query.getPage(), query.getSize()), wrapper));
    }

    public SalesShipmentDetail detail(Long id) {
        SalShipment shipment = shipmentMapper.selectById(id);
        if (shipment == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "出库单不存在");
        }
        List<SalShipmentItem> items = shipmentItemMapper.selectList(
                new QueryWrapper<SalShipmentItem>().eq("shipment_id", id).orderByAsc("id"));
        return new SalesShipmentDetail(shipment, items);
    }

    @Transactional(rollbackFor = Exception.class)
    public Long save(SalesShipmentRequest request) {
        SalOrder order = orderMapper.selectById(request.getOrderId());
        if (order == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "销售订单不存在");
        }
        if (!DocStatus.CONFIRMED.name().equals(order.getStatus())
                && !DocStatus.CLOSED.name().equals(order.getStatus())) {
            throw BizException.of(ErrorCode.SAL_ORDER_STATUS_INVALID, "只有已确认的销售订单可以出库");
        }
        MdWarehouse warehouse = warehouseMapper.selectById(request.getWarehouseId());
        if (warehouse == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "仓库不存在");
        }

        SalShipment shipment;
        boolean isNew = request.getId() == null;
        if (isNew) {
            shipment = new SalShipment();
            shipment.setDocNo(docNoGenerator.next("CK", null));
            shipment.setStatus(DocStatus.DRAFT.name());
        } else {
            shipment = shipmentMapper.selectById(request.getId());
            if (shipment == null || !DocStatus.DRAFT.name().equals(shipment.getStatus())) {
                throw BizException.of(ErrorCode.SAL_ORDER_STATUS_INVALID, "出库单当前状态不允许修改");
            }
            shipmentItemMapper.delete(new QueryWrapper<SalShipmentItem>().eq("shipment_id", shipment.getId()));
        }

        shipment.setOrderId(order.getId());
        shipment.setOrderNo(order.getDocNo());
        shipment.setCustomerId(order.getCustomerId());
        shipment.setCustomerName(order.getCustomerName());
        shipment.setWarehouseId(warehouse.getId());
        shipment.setWarehouseName(warehouse.getName());
        shipment.setShipmentDate(request.getShipmentDate() == null ? LocalDate.now() : request.getShipmentDate());
        shipment.setRemark(request.getRemark());

        BigDecimal total = BigDecimal.ZERO;
        List<SalShipmentItem> items = new java.util.ArrayList<>();
        for (SalesShipmentRequest.Item row : request.getItems()) {
            if (row.getQty() == null || row.getQty().signum() <= 0) {
                throw BizException.of(ErrorCode.PARAM_ERROR, "出库数量必须大于 0");
            }
            MdMaterial material = materialMapper.selectById(row.getMaterialId());
            if (material == null) {
                throw BizException.of(ErrorCode.NOT_FOUND, "物料不存在");
            }
            SalShipmentItem item = new SalShipmentItem();
            item.setShipmentId(shipment.getId());
            item.setOrderItemId(row.getOrderItemId());
            item.setMaterialId(material.getId());
            item.setMaterialCode(material.getCode());
            item.setMaterialName(material.getName());
            item.setUnitName(material.getUnitName());
            // 多单位：录入可以按副单位，落库折算成主单位（库存扣减只认主单位）
            BigDecimal rate = Units.rate(row.getUnit(), material.getUnitName(),
                    material.getAuxUnitName(), material.getAuxRate());
            item.setInputUnit(row.getUnit() != null && !row.getUnit().isBlank()
                    ? row.getUnit() : material.getUnitName());
            item.setInputQty(row.getQty());
            item.setInputRate(rate);
            item.setQty(Units.toMainQty(row.getQty(), rate));
            item.setPrice(Units.toMainPrice(row.getPrice(), rate));
            item.setBatchNo(row.getBatchNo());
            item.setAmount(row.getQty().multiply(row.getPrice()).setScale(2, RoundingMode.HALF_UP));
            items.add(item);
            total = total.add(item.getAmount());
        }
        shipment.setTotalAmount(total);

        if (isNew) {
            shipmentMapper.insert(shipment);
        } else {
            shipmentMapper.updateById(shipment);
        }
        for (SalShipmentItem item : items) {
            item.setShipmentId(shipment.getId());
            shipmentItemMapper.insert(item);
        }
        return shipment.getId();
    }

    @Transactional(rollbackFor = Exception.class)
    public void confirm(Long id) {
        SalShipment shipment = shipmentMapper.selectById(id);
        if (shipment == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "出库单不存在");
        }
        if (!DocStatus.DRAFT.name().equals(shipment.getStatus())) {
            throw BizException.of(ErrorCode.SAL_ORDER_STATUS_INVALID, "只有草稿状态可确认出库");
        }
        List<SalShipmentItem> items = shipmentItemMapper.selectList(
                new QueryWrapper<SalShipmentItem>().eq("shipment_id", id));
        if (items.isEmpty()) {
            throw BizException.of(ErrorCode.SAL_ORDER_STATUS_INVALID, "出库单没有明细");
        }

        BigDecimal total = BigDecimal.ZERO;
        BigDecimal totalCost = BigDecimal.ZERO;
        BigDecimal totalExTax = BigDecimal.ZERO;
        for (SalShipmentItem item : items) {
            if (item.getOrderItemId() != null) {
                SalOrderItem orderItem = orderItemMapper.selectForUpdate(item.getOrderItemId());
                if (orderItem != null) {
                    BigDecimal shipped = orderItem.getShippedQty() == null
                            ? BigDecimal.ZERO : orderItem.getShippedQty();
                    BigDecimal canShip = orderItem.getQty().subtract(shipped);
                    if (item.getQty().compareTo(canShip) > 0) {
                        throw BizException.of(ErrorCode.SAL_SHIPMENT_QTY_EXCEED,
                                String.format("%s 可出库数量仅剩 %s", orderItem.getMaterialName(),
                                        canShip.stripTrailingZeros().toPlainString()));
                    }
                    orderItem.setShippedQty(shipped.add(item.getQty()));
                    orderItemMapper.updateById(orderItem);
                }
            }

            StockChangeResult result = inventoryService.changeStock(StockChangeCommand.builder()
                    .bizType(BizType.SAL_SHIPMENT)
                    .docNo(shipment.getDocNo())
                    .warehouseId(shipment.getWarehouseId())
                    .materialId(item.getMaterialId())
                    .qty(item.getQty())
                    .batchNo(item.getBatchNo())
                    .refType("SAL_SHIPMENT")
                    .refId(shipment.getId())
                    .build());
            item.setCostAmount(result.getAmount());
            shipmentItemMapper.updateById(item);

            total = total.add(item.getAmount());
            totalCost = totalCost.add(result.getAmount());
            MdMaterial material = materialMapper.selectById(item.getMaterialId());
            totalExTax = totalExTax.add(exTax(item.getAmount(),
                    material == null ? BigDecimal.ZERO : material.getTaxRate()));
        }

        BigDecimal taxAmount = total.subtract(totalExTax);
        arApService.create("AR", "CUSTOMER", shipment.getCustomerId(), shipment.getCustomerName(),
                "SAL_SHIPMENT", shipment.getId(), shipment.getDocNo(), total, shipment.getShipmentDate(),
                "销售出库自动挂账", totalExTax, taxAmount, true);

        shipment.setTotalAmount(total);
        shipment.setAmountExTax(totalExTax);
        shipment.setTaxAmount(taxAmount);
        shipment.setCostAmount(totalCost);
        shipment.setStatus(DocStatus.CONFIRMED.name());
        shipment.setConfirmedAt(LocalDateTime.now());
        shipmentMapper.updateById(shipment);

        refreshOrderStatus(shipment.getOrderId());
        pluginRegistry.publishConfirmed(com.liteerp.common.plugin.DocumentEvent.of(
                "SAL_SHIPMENT", shipment.getDocNo(), shipment.getId(),
                shipment.getCustomerId(), total));
        log.info("销售出库完成 docNo={} 销售额={} 成本={}", shipment.getDocNo(), total, totalCost);
    }

    @Transactional(rollbackFor = Exception.class)
    public void cancel(Long id) {
        SalShipment shipment = shipmentMapper.selectById(id);
        if (shipment == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "出库单不存在");
        }
        if (!DocStatus.DRAFT.name().equals(shipment.getStatus())) {
            throw BizException.of(ErrorCode.SAL_ORDER_STATUS_INVALID,
                    "已确认的出库单需先做红字回冲，不能直接作废");
        }
        shipment.setStatus(DocStatus.CANCELLED.name());
        shipmentMapper.updateById(shipment);
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        SalShipment shipment = shipmentMapper.selectById(id);
        if (shipment == null) {
            return;
        }
        if (!DocStatus.DRAFT.name().equals(shipment.getStatus())) {
            throw BizException.of(ErrorCode.SAL_ORDER_STATUS_INVALID, "只有草稿可以删除");
        }
        shipmentItemMapper.delete(new QueryWrapper<SalShipmentItem>().eq("shipment_id", id));
        shipmentMapper.deleteById(id);
    }

    /**
     * 红冲已确认的出库单（销售退货）。
     *
     * <p>与采购入库红冲镜像：反向加库存 → 回退订单发货进度 → 作废应收台账 → 单据置 REVERSED。</p>
     *
     * <p>关键细节：退回的库存按<b>原出库成本</b>入账，而不是按当前均价。
     * 否则一进一出会把毛利做平，看起来"这笔生意没赚没赔"，而实际是退货。</p>
     */
    @Transactional(rollbackFor = Exception.class)
    public void reverse(Long id, String reason) {
        SalShipment shipment = shipmentMapper.selectById(id);
        if (shipment == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "出库单不存在");
        }
        if (DocStatus.REVERSED.name().equals(shipment.getStatus())) {
            throw BizException.of(ErrorCode.DOC_ALREADY_REVERSED, "该出库单已红冲，不能重复操作");
        }
        if (!DocStatus.CONFIRMED.name().equals(shipment.getStatus())) {
            throw BizException.of(ErrorCode.DOC_STATUS_NOT_REVERSIBLE,
                    "只有已确认的出库单可以红冲，当前状态：" + shipment.getStatus());
        }

        arApService.reverseBySource("SAL_SHIPMENT", id);

        List<SalShipmentItem> items = shipmentItemMapper.selectList(
                new QueryWrapper<SalShipmentItem>().eq("shipment_id", id));
        for (SalShipmentItem item : items) {
            if (item.getOrderItemId() != null) {
                SalOrderItem orderItem = orderItemMapper.selectForUpdate(item.getOrderItemId());
                if (orderItem != null) {
                    BigDecimal shipped = nvl(orderItem.getShippedQty());
                    BigDecimal after = shipped.subtract(item.getQty());
                    orderItem.setShippedQty(after.signum() < 0 ? BigDecimal.ZERO : after);
                    orderItemMapper.updateById(orderItem);
                }
            }
            BigDecimal unitCost = item.getCostAmount() == null || item.getQty() == null || item.getQty().signum() == 0
                    ? BigDecimal.ZERO
                    : item.getCostAmount().divide(item.getQty(), 4, RoundingMode.HALF_UP);
            inventoryService.changeStock(StockChangeCommand.builder()
                    .bizType(BizType.SAL_SHIPMENT_REVERSE)
                    .docNo(shipment.getDocNo())
                    .warehouseId(shipment.getWarehouseId())
                    .materialId(item.getMaterialId())
                    .qty(item.getQty())
                    .batchNo(item.getBatchNo())
                    .unitCost(unitCost)
                    .refType("SAL_SHIPMENT")
                    .refId(shipment.getId())
                    .remark("红冲出库：" + (reason == null ? "未填写原因" : reason))
                    .build());
        }

        shipment.setStatus(DocStatus.REVERSED.name());
        shipment.setReversedAt(LocalDateTime.now());
        shipment.setReverseReason(reason);
        shipmentMapper.updateById(shipment);

        rollbackOrderStatus(shipment.getOrderId());
        log.info("销售出库红冲完成 docNo={} 原因={}", shipment.getDocNo(), reason);
    }

    private void rollbackOrderStatus(Long orderId) {
        if (orderId == null) {
            return;
        }
        SalOrder order = orderMapper.selectById(orderId);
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

    private void refreshOrderStatus(Long orderId) {
        if (orderId == null) {
            return;
        }
        SalOrder order = orderMapper.selectById(orderId);
        if (order == null || !DocStatus.CONFIRMED.name().equals(order.getStatus())) {
            return;
        }
        BigDecimal totalQty = orderItemMapper.sumQty(orderId);
        BigDecimal shipped = orderItemMapper.sumShippedQty(orderId);
        if (totalQty != null && shipped != null && totalQty.signum() > 0
                && shipped.compareTo(totalQty) >= 0) {
            order.setStatus(DocStatus.CLOSED.name());
            orderMapper.updateById(order);
        }
    }
}