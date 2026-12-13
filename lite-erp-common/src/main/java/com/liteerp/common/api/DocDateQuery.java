package com.liteerp.common.api;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.liteerp.common.exception.BizException;
import com.liteerp.common.exception.ErrorCode;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;

/**
 * 带日期区间的单据查询。
 *
 * <p>只给"按业务日期筛"的列表继承（订单 / 入库 / 出库 / 退货 / 发票）。
 * 基础档案、库存流水这类没有业务日期的列表继续用 {@link PageQuery}，
 * 免得每个接口都多两个永远为 null 的参数。
 *
 * <p>两端都含当天：用户选「12-01 到 12-01」应该能拿到当天的单据。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "单据分页查询参数（带日期区间）")
public class DocDateQuery extends PageQuery {

    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    @Schema(description = "开始日期，含当天", example = "2026-12-01")
    private LocalDate startDate;

    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    @Schema(description = "结束日期，含当天", example = "2026-12-31")
    private LocalDate endDate;

    /**
     * 把日期区间条件加到 wrapper 上。单端也生效（只传开始日期 = 从这天起）。
     *
     * @param wrapper 查询条件
     * @param column  日期列名，如 order_date
     */
    public <T> void applyDateRange(QueryWrapper<T> wrapper, String column) {
        if (startDate != null && endDate != null && startDate.isAfter(endDate)) {
            throw BizException.of(ErrorCode.PARAM_ERROR, "开始日期不能晚于结束日期");
        }
        if (startDate != null) {
            wrapper.ge(column, startDate);
        }
        if (endDate != null) {
            wrapper.le(column, endDate);
        }
    }
}