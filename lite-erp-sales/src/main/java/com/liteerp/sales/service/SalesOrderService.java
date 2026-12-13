package com.liteerp.sales.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.liteerp.common.api.DocDateQuery;
import com.liteerp.common.api.PageResult;
import com.liteerp.common.enums.DocStatus;
import com.liteerp.common.exception.BizException;
import com.liteerp.common.exception.ErrorCode;
import com.liteerp.common.plugin.PluginRegistry;
import com.liteerp.common.plugin.PolicyEvent;
import com.liteerp.common.util.DocNoGenerator;
import com.liteerp.common.util.Sorts;
import com.liteerp.common.util.Units;
import com.liteerp.finance.entity.FinArAp;
import com.liteerp.finance.mapper.FinArApMapper;
import com.liteerp.masterdata.entity.MdCustomer;
import com.liteerp.masterdata.entity.MdMaterial;
import com.liteerp.masterdata.entity.MdWarehouse;
import com.liteerp.masterdata.mapper.MdCustomerMapper;
import com.liteerp.masterdata.mapper.MdMaterialMapper;
import com.liteerp.masterdata.mapper.MdWarehouseMapper;
import com.liteerp.sales.dto.SalesOrderDetail;
import com.liteerp.sales.dto.SalesOrderRequest;
import com.liteerp.sales.entity.SalOrder;
import com.liteerp.sales.entity.SalOrderItem;
import com.liteerp.sales.entity.SalShipment;
import com.liteerp.sales.mapper.SalOrderItemMapper;
import com.liteerp.sales.mapper.SalOrderMapper;
import com.liteerp.sales.mapper.SalShipmentMapper;
import com.liteerp.common.context.TenantContext;
import com.liteerp.common.util.SqlMaps;
import com.liteerp.workflow.dto.ApprovalResult;
import com.liteerp.workflow.enums.WfBizType;
import com.liteerp.workflow.service.WfEngineService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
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
public class SalesOrderService {

    /** 列表可排序字段白名单：前端字段名 → 数据库列名 */
    private static final Map<String, String> SORTABLE = Map.of(
            "docNo", "doc_no",
            "orderDate", "order_date",
            "totalAmount", "total_amount");

    private final SalOrderMapper orderMapper;
    private final SalOrderItemMapper itemMapper;
    private final SalShipmentMapper shipmentMapper;
    private final MdCustomerMapper customerMapper;
    private final MdWarehouseMapper warehouseMapper;
    private final MdMaterialMapper materialMapper;
    private final FinArApMapper arApMapper;
    private final DocNoGenerator docNoGenerator;
    private final JdbcTemplate jdbcTemplate;
    private final WfEngineService engineService;
    private final PluginRegistry pluginRegistry;

    /** 客户信用快照：额度、已占用（未结应收）、可用余额。订单页拿它给销售员看。 */
    public record CreditSnapshot(Long customerId, String customerName, BigDecimal creditLimit,
                                 BigDecimal outstanding, BigDecimal available, BigDecimal thisOrder) {
    }

    public CreditSnapshot creditSnapshot(Long customerId, Long orderId) {
        MdCustomer customer = customerMapper.selectById(customerId);
        if (customer == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "客户不存在");
        }
        BigDecimal limit = nvl(customer.getCreditLimit());
        BigDecimal used = outstandingOf(customerId);
        BigDecimal thisOrder = BigDecimal.ZERO;
        if (orderId != null) {
            SalOrder order = orderMapper.selectById(orderId);
            if (order != null) {
                thisOrder = nvl(order.getTotalAmount());
            }
        }
        return new CreditSnapshot(customerId, customer.getName(), limit, used,
                limit.subtract(used).subtract(thisOrder), thisOrder);
    }

    /** 未结应收合计：只算 AR、还有余额、没红冲的。 */
    private BigDecimal outstandingOf(Long customerId) {
        List<FinArAp> rows = arApMapper.selectList(new QueryWrapper<FinArAp>()
                .eq("type", "AR")
                .eq("partner_id", customerId)
                .gt("balance", BigDecimal.ZERO)
                .ne("status", "SETTLED"));
        BigDecimal sum = BigDecimal.ZERO;
        for (FinArAp row : rows) {
            sum = sum.add(nvl(row.getBalance()));
        }
        return sum;
    }

    /** 明细行涉及的物料一次性取回，按 id 建索引；缺失由调用方按「物料不存在」处理。 */
    private Map<Long, MdMaterial> loadMaterials(List<SalesOrderRequest.Item> rows) {
        List<Long> ids = rows.stream()
                .map(SalesOrderRequest.Item::getMaterialId)
                .filter(java.util.Objects::nonNull)
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        return materialMapper.selectBatchIds(ids).stream()
                .collect(Collectors.toMap(MdMaterial::getId, Function.identity()));
    }

    /** 上一次成交：销售员报价时最常问的一句"上回卖他多少钱"。 */
    public record LastDeal(String materialName, String customerName, BigDecimal price,
                           String unitName, BigDecimal qty, LocalDate dealDate, String docNo) {
    }

    /**
     * 最近成交价：取该物料最近一张已确认出库单的单价。
     *
     * <p>传了 customerId 就先找这个客户的，找不到再退回全客户最近一次——销售员真正的意图是
     * "这个客户上次多少钱"，但新客户没有历史，退回全局价也比空着强，前端会把客户名一起显示出来，
     * 谁家的价一目了然，不会被误当成"这个客户的历史价"。</p>
     *
     * <p>单价是主单位口径（出库明细落库时已折算），前端要按录入口径显示时自行乘回换算率。</p>
     */
    public LastDeal lastDeal(Long materialId, Long customerId) {
        if (customerId != null) {
            LastDeal own = queryLastDeal(materialId, customerId);
            if (own != null) {
                return own;
            }
        }
        return queryLastDeal(materialId, null);
    }

    private LastDeal queryLastDeal(Long materialId, Long customerId) {
        StringBuilder sql = new StringBuilder("""
                select s.doc_no, s.customer_name, s.shipment_date,
                       i.material_name, i.unit_name, i.price, i.qty
                from sal_shipment_item i
                join sal_shipment s on s.id = i.shipment_id and s.tenant_id = i.tenant_id and s.deleted = 0
                where i.tenant_id = ? and i.material_id = ? and i.deleted = 0
                  and s.status = 'CONFIRMED'
                """);
        List<Object> args = new java.util.ArrayList<>();
        args.add(TenantContext.getTenantId());
        args.add(materialId);
        if (customerId != null) {
            sql.append(" and s.customer_id = ? ");
            args.add(customerId);
        }
        sql.append(" order by s.shipment_date desc, s.id desc limit 1 ");
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql.toString(), args.toArray());
        if (rows.isEmpty()) {
            return null;
        }
        Map<String, Object> row = SqlMaps.row(rows.get(0));
        Object date = row.get("shipmentDate");
        return new LastDeal((String) row.get("materialName"), (String) row.get("customerName"),
                row.get("price") == null ? null : new BigDecimal(row.get("price").toString()),
                (String) row.get("unitName"),
                row.get("qty") == null ? null : new BigDecimal(row.get("qty").toString()),
                date == null ? null : LocalDate.parse(date.toString().substring(0, 10)),
                (String) row.get("docNo"));
    }

    private static BigDecimal nvl(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static boolean hasAuthority(String code) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getAuthorities() == null) {
            return false;
        }
        for (GrantedAuthority authority : auth.getAuthorities()) {
            if (code.equals(authority.getAuthority())) {
                return true;
            }
        }
        return false;
    }

    public PageResult<SalOrder> page(DocDateQuery query, String status) {
        QueryWrapper<SalOrder> wrapper = new QueryWrapper<>();
        if (StringUtils.hasText(status)) {
            wrapper.eq("status", status);
        }
        if (StringUtils.hasText(query.getKeyword())) {
            String kw = query.getKeyword().trim();
            wrapper.and(w -> w.like("doc_no", kw).or().like("customer_name", kw));
        }
        query.applyDateRange(wrapper, "order_date");
        Sorts.apply(wrapper, query, SORTABLE);
        wrapper.orderByDesc("order_date").orderByDesc("created_at");
        return PageResult.of(orderMapper.selectPage(new Page<>(query.getPage(), query.getSize()), wrapper));
    }

    public SalesOrderDetail detail(Long id) {
        SalOrder order = orderMapper.selectById(id);
        if (order == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "销售订单不存在");
        }
        List<SalOrderItem> items = itemMapper.selectList(
                new QueryWrapper<SalOrderItem>().eq("order_id", id).orderByAsc("id"));
        return new SalesOrderDetail(order, items);
    }

    @Transactional(rollbackFor = Exception.class)
    public Long save(SalesOrderRequest request) {
        MdCustomer customer = customerMapper.selectById(request.getCustomerId());
        if (customer == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "客户不存在");
        }
        MdWarehouse warehouse = request.getWarehouseId() == null ? null
                : warehouseMapper.selectById(request.getWarehouseId());

        SalOrder order;
        boolean isNew = request.getId() == null;
        if (isNew) {
            order = new SalOrder();
            order.setDocNo(docNoGenerator.next("XS", null));
            order.setStatus(DocStatus.DRAFT.name());
        } else {
            order = orderMapper.selectById(request.getId());
            if (order == null || !DocStatus.DRAFT.name().equals(order.getStatus())) {
                throw BizException.of(ErrorCode.SAL_ORDER_STATUS_INVALID, "只有草稿状态可修改");
            }
            itemMapper.delete(new QueryWrapper<SalOrderItem>().eq("order_id", order.getId()));
        }

        order.setCustomerId(customer.getId());
        order.setCustomerName(customer.getName());
        order.setOrderDate(request.getOrderDate() == null ? LocalDate.now() : request.getOrderDate());
        order.setDeliveryDate(request.getDeliveryDate());
        order.setWarehouseId(warehouse == null ? null : warehouse.getId());
        order.setWarehouseName(warehouse == null ? null : warehouse.getName());
        order.setRemark(request.getRemark());

        BigDecimal total = BigDecimal.ZERO;
        List<SalOrderItem> items = new java.util.ArrayList<>();
        List<PolicyEvent> floorBreaches = new java.util.ArrayList<>();
        // 明细行引用的物料一次取回：逐行 selectById 在 20 行订单上就是 21 次查库
        Map<Long, MdMaterial> materialMap = loadMaterials(request.getItems());
        for (SalesOrderRequest.Item row : request.getItems()) {
            if (row.getQty() == null || row.getQty().signum() <= 0) {
                throw BizException.of(ErrorCode.PARAM_ERROR, "销售数量必须大于 0");
            }
            MdMaterial material = materialMap.get(row.getMaterialId());
            if (material == null) {
                throw BizException.of(ErrorCode.NOT_FOUND, "物料不存在");
            }
            SalOrderItem item = new SalOrderItem();
            item.setOrderId(order.getId());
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
            item.setShippedQty(BigDecimal.ZERO);
            item.setPrice(Units.toMainPrice(row.getPrice(), rate));
            item.setAmount(row.getQty().multiply(row.getPrice()).setScale(2, RoundingMode.HALF_UP));

            // 最低售价闸门：按主单位口径比较，避免"按吨录入"和"按公斤限价"对不上
            BigDecimal floor = nvl(material.getMinPrice());
            if (floor.signum() > 0 && item.getPrice().compareTo(floor) < 0) {
                if (!hasAuthority("sal:price-override")) {
                    throw BizException.of(ErrorCode.SAL_PRICE_BELOW_FLOOR, String.format(
                            "物料 %s（%s）报价 %s 低于最低售价 %s，需要审批放行",
                            material.getName(), material.getCode(),
                            item.getPrice().stripTrailingZeros().toPlainString(),
                            floor.stripTrailingZeros().toPlainString()));
                }
                // 放行也是一条业务事实：留给插件记审批、推提醒
                floorBreaches.add(new PolicyEvent("FLOOR_OVERRIDE", null, order.getCustomerId(),
                        order.getCustomerName(), item.getPrice(), floor));
            }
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
        for (SalOrderItem item : items) {
            item.setOrderId(order.getId());
            itemMapper.insert(item);
        }
        // 单号在插入后才生成，事件放到这里发，插件拿到的是一条完整记录
        for (PolicyEvent breach : floorBreaches) {
            pluginRegistry.publishPolicyBreached(new PolicyEvent(breach.kind(), order.getDocNo(),
                    breach.partnerId(), breach.partnerName(), breach.amount(), breach.limit()));
        }
        return order.getId();
    }

    @Transactional(rollbackFor = Exception.class)
    public void confirm(Long id) {
        SalOrder order = orderMapper.selectById(id);
        if (order == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "销售订单不存在");
        }
        if (!DocStatus.DRAFT.name().equals(order.getStatus())) {
            throw BizException.of(ErrorCode.SAL_ORDER_STATUS_INVALID, "只有草稿状态可确认");
        }
        Long count = itemMapper.selectCount(new QueryWrapper<SalOrderItem>().eq("order_id", id));
        if (count == null || count == 0) {
            throw BizException.of(ErrorCode.SAL_ORDER_STATUS_INVALID, "订单没有明细，无法确认");
        }
        postOrder(order);
    }

    /**
     * 提交审批。没配流程或金额未达阈值时直接过账，否则单据转"审批中"。
     *
     * <p>信用额度闸门放在过账那一刻（审批通过时）而不是提交时：
     * 越线放行本来就是审批人要做的决定，让审批人在自己的权限下撞到这道闸门最合理。</p>
     */
    @Transactional(rollbackFor = Exception.class)
    public ApprovalResult submit(Long id) {
        SalOrder order = orderMapper.selectById(id);
        if (order == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "销售订单不存在");
        }
        if (!DocStatus.DRAFT.name().equals(order.getStatus())) {
            throw BizException.of(ErrorCode.SAL_ORDER_STATUS_INVALID, "只有草稿状态可提交");
        }
        Long count = itemMapper.selectCount(new QueryWrapper<SalOrderItem>().eq("order_id", id));
        if (count == null || count == 0) {
            throw BizException.of(ErrorCode.SAL_ORDER_STATUS_INVALID, "订单没有明细，无法提交");
        }

        ApprovalResult result = engineService.submit(WfBizType.SAL_ORDER.name(), id, order.getDocNo(),
                "销售订单 " + order.getDocNo() + " · " + order.getCustomerName(), order.getTotalAmount());
        if (result.isInstant()) {
            postOrder(order);
        } else {
            // 同采购：用状态条件更新挡住并发重复提交，避免一张单出现两条 RUNNING 实例
            int moved = orderMapper.update(null, new UpdateWrapper<SalOrder>()
                    .eq("id", id).eq("status", DocStatus.DRAFT.name())
                    .set("status", DocStatus.PENDING.name()));
            if (moved == 0) {
                throw BizException.of(ErrorCode.SAL_ORDER_STATUS_INVALID, "单据已被提交，请刷新后重试");
            }
        }
        return result;
    }

    /** 审批通过：引擎回调，此时才真正占用信用额度并过账 */
    @Transactional(rollbackFor = Exception.class)
    public void approvePassed(Long id) {
        SalOrder order = orderMapper.selectById(id);
        if (order == null) {
            return;
        }
        if (!DocStatus.PENDING.name().equals(order.getStatus())) {
            throw BizException.of(ErrorCode.SAL_ORDER_STATUS_INVALID, "订单不在审批中，无法过账");
        }
        postOrder(order);
    }

    /** 驳回或撤回：退回草稿，改完可重新提交 */
    @Transactional(rollbackFor = Exception.class)
    public void approveRejected(Long id) {
        SalOrder order = orderMapper.selectById(id);
        if (order == null) {
            return;
        }
        if (!DocStatus.PENDING.name().equals(order.getStatus())) {
            return;
        }
        order.setStatus(DocStatus.DRAFT.name());
        orderMapper.updateById(order);
    }

    /** 过账：信用额度闸门 + 状态更新，确认与审批通过共用 */
    private void postOrder(SalOrder order) {
        // 信用额度闸门：确认即占用。0 表示不设限，老数据保持原行为。
        MdCustomer customer = customerMapper.selectById(order.getCustomerId());
        if (customer != null) {
            BigDecimal limit = nvl(customer.getCreditLimit());
            if (limit.signum() > 0) {
                BigDecimal used = outstandingOf(customer.getId());
                BigDecimal amount = nvl(order.getTotalAmount());
                if (used.add(amount).compareTo(limit) > 0) {
                    if (!hasAuthority("sal:credit-override")) {
                        throw BizException.of(ErrorCode.SAL_CREDIT_EXCEED, String.format(
                                "客户 %s 信用额度 %s，已占用 %s，本单 %s，超出 %s；需要审批放行",
                                customer.getName(),
                                limit.stripTrailingZeros().toPlainString(),
                                used.stripTrailingZeros().toPlainString(),
                                amount.stripTrailingZeros().toPlainString(),
                                used.add(amount).subtract(limit).stripTrailingZeros().toPlainString()));
                    }
                    pluginRegistry.publishPolicyBreached(new PolicyEvent("CREDIT_OVERRIDE", order.getDocNo(),
                            customer.getId(), customer.getName(), amount, limit));
                }
            }
        }

        order.setStatus(DocStatus.CONFIRMED.name());
        order.setConfirmedAt(LocalDateTime.now());
        orderMapper.updateById(order);
    }

    @Transactional(rollbackFor = Exception.class)
    public void close(Long id) {
        SalOrder order = orderMapper.selectById(id);
        if (order == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "销售订单不存在");
        }
        if (!DocStatus.CONFIRMED.name().equals(order.getStatus())) {
            throw BizException.of(ErrorCode.SAL_ORDER_STATUS_INVALID, "只有已确认的订单可关闭");
        }
        order.setStatus(DocStatus.CLOSED.name());
        orderMapper.updateById(order);
    }

    @Transactional(rollbackFor = Exception.class)
    public void cancel(Long id) {
        SalOrder order = orderMapper.selectById(id);
        if (order == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "销售订单不存在");
        }
        if (DocStatus.CANCELLED.name().equals(order.getStatus())) {
            return;
        }
        Long shipments = shipmentMapper.selectCount(new QueryWrapper<SalShipment>()
                .eq("order_id", id).eq("status", DocStatus.CONFIRMED.name()));
        if (shipments != null && shipments > 0) {
            throw BizException.of(ErrorCode.SAL_ORDER_STATUS_INVALID, "订单已发生出库，不能作废");
        }
        order.setStatus(DocStatus.CANCELLED.name());
        orderMapper.updateById(order);
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        SalOrder order = orderMapper.selectById(id);
        if (order == null) {
            return;
        }
        if (!DocStatus.DRAFT.name().equals(order.getStatus())) {
            throw BizException.of(ErrorCode.SAL_ORDER_STATUS_INVALID, "只有草稿可以删除");
        }
        itemMapper.delete(new QueryWrapper<SalOrderItem>().eq("order_id", id));
        orderMapper.deleteById(id);
    }
}
