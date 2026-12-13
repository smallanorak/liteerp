package com.liteerp.purchase.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.liteerp.common.api.DocDateQuery;
import com.liteerp.common.api.PageResult;
import com.liteerp.common.enums.DocStatus;
import com.liteerp.common.exception.BizException;
import com.liteerp.common.exception.ErrorCode;
import com.liteerp.common.util.DocNoGenerator;
import com.liteerp.common.util.Sorts;
import com.liteerp.common.util.Units;
import com.liteerp.masterdata.entity.MdMaterial;
import com.liteerp.masterdata.entity.MdSupplier;
import com.liteerp.masterdata.entity.MdWarehouse;
import com.liteerp.masterdata.mapper.MdMaterialMapper;
import com.liteerp.masterdata.mapper.MdSupplierMapper;
import com.liteerp.masterdata.mapper.MdWarehouseMapper;
import com.liteerp.purchase.dto.PurchaseOrderDetail;
import com.liteerp.purchase.dto.PurchaseOrderRequest;
import com.liteerp.purchase.entity.PurOrder;
import com.liteerp.purchase.entity.PurOrderItem;
import com.liteerp.purchase.entity.PurReceipt;
import com.liteerp.purchase.mapper.PurOrderItemMapper;
import com.liteerp.purchase.mapper.PurOrderMapper;
import com.liteerp.purchase.mapper.PurReceiptMapper;
import com.liteerp.workflow.dto.ApprovalResult;
import com.liteerp.workflow.enums.WfBizType;
import com.liteerp.workflow.service.WfEngineService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class PurchaseOrderService {

    /** 列表可排序字段白名单：前端字段名 → 数据库列名 */
    private static final Map<String, String> SORTABLE = Map.of(
            "docNo", "doc_no",
            "orderDate", "order_date",
            "totalAmount", "total_amount");

    private final PurOrderMapper orderMapper;
    private final PurOrderItemMapper itemMapper;
    private final PurReceiptMapper receiptMapper;
    private final MdSupplierMapper supplierMapper;
    private final MdWarehouseMapper warehouseMapper;
    private final MdMaterialMapper materialMapper;
    private final DocNoGenerator docNoGenerator;
    private final WfEngineService engineService;

    public PageResult<PurOrder> page(DocDateQuery query, String status) {
        QueryWrapper<PurOrder> wrapper = new QueryWrapper<>();
        if (StringUtils.hasText(status)) {
            wrapper.eq("status", status);
        }
        if (StringUtils.hasText(query.getKeyword())) {
            String kw = query.getKeyword().trim();
            wrapper.and(w -> w.like("doc_no", kw).or().like("supplier_name", kw));
        }
        query.applyDateRange(wrapper, "order_date");
        Sorts.apply(wrapper, query, SORTABLE);
        wrapper.orderByDesc("order_date").orderByDesc("created_at");
        return PageResult.of(orderMapper.selectPage(new Page<>(query.getPage(), query.getSize()), wrapper));
    }

    public PurchaseOrderDetail detail(Long id) {
        PurOrder order = orderMapper.selectById(id);
        if (order == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "采购订单不存在");
        }
        List<PurOrderItem> items = itemMapper.selectList(
                new QueryWrapper<PurOrderItem>().eq("order_id", id).orderByAsc("id"));
        return new PurchaseOrderDetail(order, items);
    }

    @Transactional(rollbackFor = Exception.class)
    public Long save(PurchaseOrderRequest request) {
        MdSupplier supplier = supplierMapper.selectById(request.getSupplierId());
        if (supplier == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "供应商不存在");
        }
        MdWarehouse warehouse = request.getWarehouseId() == null ? null
                : warehouseMapper.selectById(request.getWarehouseId());

        PurOrder order;
        boolean isNew = request.getId() == null;
        if (isNew) {
            order = new PurOrder();
            order.setDocNo(docNoGenerator.next("CG", null));
            order.setStatus(DocStatus.DRAFT.name());
        } else {
            order = orderMapper.selectById(request.getId());
            requireDraft(order == null ? null : order.getStatus(), "采购订单");
            itemMapper.delete(new QueryWrapper<PurOrderItem>().eq("order_id", order.getId()));
        }

        order.setSupplierId(supplier.getId());
        order.setSupplierName(supplier.getName());
        order.setOrderDate(request.getOrderDate() == null ? LocalDate.now() : request.getOrderDate());
        order.setExpectDate(request.getExpectDate());
        order.setWarehouseId(warehouse == null ? null : warehouse.getId());
        order.setWarehouseName(warehouse == null ? null : warehouse.getName());
        order.setRemark(request.getRemark());

        BigDecimal total = BigDecimal.ZERO;
        List<PurOrderItem> items = new java.util.ArrayList<>();
        // 明细行引用的物料一次取回，避免逐行 selectById
        Map<Long, MdMaterial> materialMap = loadMaterials(request.getItems());
        for (PurchaseOrderRequest.Item row : request.getItems()) {
            if (row.getQty() == null || row.getQty().signum() <= 0) {
                throw BizException.of(ErrorCode.PARAM_ERROR, "采购数量必须大于 0");
            }
            MdMaterial material = materialMap.get(row.getMaterialId());
            if (material == null) {
                throw BizException.of(ErrorCode.NOT_FOUND, "物料不存在");
            }
            PurOrderItem item = new PurOrderItem();
            item.setOrderId(order.getId());
            item.setMaterialId(material.getId());
            item.setMaterialCode(material.getCode());
            item.setMaterialName(material.getName());
            item.setUnitName(material.getUnitName());
            // 多单位：录入可以按副单位（吨/桶/箱），落库一律折算成主单位
            BigDecimal rate = Units.rate(row.getUnit(), material.getUnitName(),
                    material.getAuxUnitName(), material.getAuxRate());
            item.setInputUnit(StringUtils.hasText(row.getUnit()) ? row.getUnit() : material.getUnitName());
            item.setInputQty(row.getQty());
            item.setInputRate(rate);
            item.setQty(Units.toMainQty(row.getQty(), rate));
            item.setReceivedQty(BigDecimal.ZERO);
            item.setPrice(Units.toMainPrice(row.getPrice(), rate));
            item.setAmount(row.getQty().multiply(row.getPrice()).setScale(2, RoundingMode.HALF_UP));
            item.setRemark(row.getRemark());
            items.add(item);
            total = total.add(item.getAmount());
        }
        order.setTotalAmount(total);

        if (isNew) {
            orderMapper.insert(order);
        } else {
            orderMapper.updateById(order);
        }
        for (PurOrderItem item : items) {
            item.setOrderId(order.getId());
            itemMapper.insert(item);
        }
        return order.getId();
    }

    @Transactional(rollbackFor = Exception.class)
    public void confirm(Long id) {
        PurOrder order = orderMapper.selectById(id);
        if (order == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "采购订单不存在");
        }
        if (!DocStatus.DRAFT.name().equals(order.getStatus())) {
            throw BizException.of(ErrorCode.PUR_ORDER_STATUS_INVALID, "只有草稿状态可确认");
        }
        Long itemCount = itemMapper.selectCount(new QueryWrapper<PurOrderItem>().eq("order_id", id));
        if (itemCount == null || itemCount == 0) {
            throw BizException.of(ErrorCode.PUR_ORDER_STATUS_INVALID, "订单没有明细，无法确认");
        }
        order.setStatus(DocStatus.CONFIRMED.name());
        order.setConfirmedAt(LocalDateTime.now());
        orderMapper.updateById(order);
    }

    /**
     * 提交审批。没配流程、或金额没到阈值时引擎直接返回 instant，这里立即过账，
     * 所以前端只需要一个"提交"按钮，配不配审批都由后端决定。
     */
    @Transactional(rollbackFor = Exception.class)
    public ApprovalResult submit(Long id) {
        PurOrder order = orderMapper.selectById(id);
        if (order == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "采购订单不存在");
        }
        if (!DocStatus.DRAFT.name().equals(order.getStatus())) {
            throw BizException.of(ErrorCode.PUR_ORDER_STATUS_INVALID, "只有草稿状态可提交");
        }
        Long itemCount = itemMapper.selectCount(new QueryWrapper<PurOrderItem>().eq("order_id", id));
        if (itemCount == null || itemCount == 0) {
            throw BizException.of(ErrorCode.PUR_ORDER_STATUS_INVALID, "订单没有明细，无法提交");
        }

        ApprovalResult result = engineService.submit(WfBizType.PUR_ORDER.name(), id, order.getDocNo(),
                "采购订单 " + order.getDocNo() + " · " + order.getSupplierName(), order.getTotalAmount());
        if (result.isInstant()) {
            confirm(id);
        } else {
            // 状态条件更新：连点两次或两个终端同时提交，只有一次能把 DRAFT 改成 PENDING，
            // 第二次影响行数为 0，整笔事务回滚（引擎刚建的实例一起回滚），不会留双实例
            int moved = orderMapper.update(null, new UpdateWrapper<PurOrder>()
                    .eq("id", id).eq("status", DocStatus.DRAFT.name())
                    .set("status", DocStatus.PENDING.name()));
            if (moved == 0) {
                throw BizException.of(ErrorCode.PUR_ORDER_STATUS_INVALID, "单据已被提交，请刷新后重试");
            }
        }
        return result;
    }

    /** 审批通过：引擎回调，单据从审批中过账为已确认 */
    @Transactional(rollbackFor = Exception.class)
    public void approvePassed(Long id) {
        PurOrder order = orderMapper.selectById(id);
        if (order == null) {
            return;
        }
        if (!DocStatus.PENDING.name().equals(order.getStatus())) {
            throw BizException.of(ErrorCode.PUR_ORDER_STATUS_INVALID, "订单不在审批中，无法过账");
        }
        order.setStatus(DocStatus.CONFIRMED.name());
        order.setConfirmedAt(LocalDateTime.now());
        orderMapper.updateById(order);
    }

    /** 驳回或撤回：退回草稿，允许改完重新提交 */
    @Transactional(rollbackFor = Exception.class)
    public void approveRejected(Long id) {
        PurOrder order = orderMapper.selectById(id);
        if (order == null) {
            return;
        }
        if (!DocStatus.PENDING.name().equals(order.getStatus())) {
            return;
        }
        order.setStatus(DocStatus.DRAFT.name());
        orderMapper.updateById(order);
    }

    /**
     * 关闭订单（全部入库时由入库服务自动调用，也可人工强制关闭）。
     */
    @Transactional(rollbackFor = Exception.class)
    public void close(Long id) {
        PurOrder order = orderMapper.selectById(id);
        if (order == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "采购订单不存在");
        }
        if (!DocStatus.CONFIRMED.name().equals(order.getStatus())) {
            throw BizException.of(ErrorCode.PUR_ORDER_STATUS_INVALID, "只有已确认的订单可关闭");
        }
        order.setStatus(DocStatus.CLOSED.name());
        orderMapper.updateById(order);
    }

    @Transactional(rollbackFor = Exception.class)
    public void cancel(Long id) {
        PurOrder order = orderMapper.selectById(id);
        if (order == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "采购订单不存在");
        }
        if (DocStatus.CANCELLED.name().equals(order.getStatus())) {
            return;
        }
        Long receipts = receiptMapper.selectCount(new QueryWrapper<PurReceipt>()
                .eq("order_id", id).eq("status", DocStatus.CONFIRMED.name()));
        if (receipts != null && receipts > 0) {
            throw BizException.of(ErrorCode.PUR_ORDER_STATUS_INVALID, "订单已发生入库，不能作废");
        }
        order.setStatus(DocStatus.CANCELLED.name());
        orderMapper.updateById(order);
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        PurOrder order = orderMapper.selectById(id);
        if (order == null) {
            return;
        }
        requireDraft(order.getStatus(), "采购订单");
        itemMapper.delete(new QueryWrapper<PurOrderItem>().eq("order_id", id));
        orderMapper.deleteById(id);
    }

    private void requireDraft(String status, String name) {
        if (status == null || !DocStatus.DRAFT.name().equals(status)) {
            throw BizException.of(ErrorCode.PUR_ORDER_STATUS_INVALID, name + "当前状态不允许修改");
        }
    }

    /** 明细行涉及的物料一次性取回，按 id 建索引；缺失由调用方按「物料不存在」处理。 */
    private Map<Long, MdMaterial> loadMaterials(List<PurchaseOrderRequest.Item> rows) {
        List<Long> ids = rows.stream()
                .map(PurchaseOrderRequest.Item::getMaterialId)
                .filter(java.util.Objects::nonNull)
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        return materialMapper.selectBatchIds(ids).stream()
                .collect(Collectors.toMap(MdMaterial::getId, Function.identity()));
    }
}