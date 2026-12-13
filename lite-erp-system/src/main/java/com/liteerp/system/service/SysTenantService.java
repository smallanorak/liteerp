package com.liteerp.system.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.liteerp.common.api.PageQuery;
import com.liteerp.common.api.PageResult;
import com.liteerp.common.context.TenantContext;
import com.liteerp.common.exception.BizException;
import com.liteerp.common.exception.ErrorCode;
import com.liteerp.system.entity.SysTenant;
import com.liteerp.system.mapper.SysTenantMapper;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 租户管理。sys_tenant 在租户插件里是豁免表，因此这里的查询不需要带 tenant_id。
 *
 * <p>开通租户复用 {@link TenantProvisionService}，保证"新租户一登录就能用"——
 * 角色、授权、管理员一次到位，而不是让实施人员手工点几十个勾。</p>
 *
 * <p>删除是物理删除：建库时所有业务表都带 tenant_id 且没有外键，所以按
 * {@code tenant_id} 逐表清理即可，无需级联配置。真正危险的是"删错账套"，
 * 因此删除要求调用方把租户编码原样回填一遍，并且拒绝删除默认账套与当前登录账套。</p>
 */
@Service
@RequiredArgsConstructor
public class SysTenantService {

    /** 默认账套：删掉就没人能登录了，任何情况下都不许删 */
    private static final long DEFAULT_TENANT_ID = 1L;

    private final SysTenantMapper tenantMapper;
    private final TenantProvisionService provisionService;
    private final JdbcTemplate jdbcTemplate;

    public PageResult<SysTenant> page(PageQuery query) {
        QueryWrapper<SysTenant> wrapper = new QueryWrapper<>();
        if (StringUtils.hasText(query.getKeyword())) {
            String kw = query.getKeyword().trim();
            wrapper.and(w -> w.like("code", kw).or().like("name", kw)
                    .or().like("contact_name", kw).or().like("contact_phone", kw));
        }
        wrapper.orderByDesc("created_at");
        return PageResult.of(tenantMapper.selectPage(new Page<>(query.getPage(), query.getSize()), wrapper));
    }

    public SysTenant detail(Long id) {
        SysTenant tenant = tenantMapper.selectById(id);
        if (tenant == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "租户不存在");
        }
        return tenant;
    }

    @Transactional(rollbackFor = Exception.class)
    public Long create(TenantCreateRequest request) {
        if (!StringUtils.hasText(request.getCode()) || !StringUtils.hasText(request.getName())) {
            throw BizException.of(ErrorCode.PARAM_ERROR, "租户编码和名称不能为空");
        }
        String code = request.getCode().trim();
        if (!code.matches("[a-z0-9][a-z0-9_-]{1,31}")) {
            throw BizException.of(ErrorCode.PARAM_ERROR,
                    "租户编码只允许小写字母、数字、下划线和短横线，长度 2–32");
        }
        Long tenantId = provisionService.provision(code, request.getName().trim(),
                request.getPlan(), request.getContactName(), request.getContactPhone(),
                request.getAdminUsername(), request.getAdminPassword());

        SysTenant tenant = tenantMapper.selectById(tenantId);
        if (tenant != null && request.getExpireAt() != null) {
            tenant.setExpireAt(request.getExpireAt());
            tenantMapper.updateById(tenant);
        }
        return tenantId;
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateStatus(Long id, Integer status) {
        SysTenant tenant = detail(id);
        if (status == null || (status != 0 && status != 1)) {
            throw BizException.of(ErrorCode.PARAM_ERROR, "状态只能是 0（停用）或 1（启用）");
        }
        if (id == 1L && status == 0) {
            throw BizException.of(ErrorCode.PARAM_ERROR, "默认账套不允许停用，否则谁也进不来");
        }
        tenant.setStatus(status);
        tenantMapper.updateById(tenant);
    }

    @Transactional(rollbackFor = Exception.class)
    public void renew(Long id, LocalDateTime expireAt) {
        SysTenant tenant = detail(id);
        tenant.setExpireAt(expireAt);
        tenantMapper.updateById(tenant);
    }

    /**
     * 删除前先看一眼这个账套里有什么：界面拿这个数字写进确认弹窗，
     * 避免"以为是个空账套，其实有半年的单据"。
     */
    public Map<String, Long> impact(Long id) {
        detail(id);
        Map<String, Long> out = new LinkedHashMap<>();
        out.put("users", countOf("sys_user", id));
        out.put("materials", countOf("md_material", id));
        out.put("partners", countOf("md_customer", id) + countOf("md_supplier", id));
        out.put("purchaseOrders", countOf("pur_order", id));
        out.put("salesOrders", countOf("sal_order", id));
        out.put("invoices", countOf("fin_invoice", id));
        return out;
    }

    /**
     * 物理删除一个账套：清掉所有带 tenant_id 的业务数据，再删 sys_tenant 行。
     *
     * <p>这是运维口子，不属于客户能看到的界面功能：只有运营账套（默认账套）的管理员
     * 能调，租户自己的管理员即便拿到权限码也会被挡在这里。删之前仍要求回填租户编码，
     * 防止脚本里把 id 拼错删到隔壁。</p>
     *
     * @param confirmCode 必须等于该租户的编码
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> delete(Long id, String confirmCode) {
        SysTenant tenant = detail(id);
        if (id == DEFAULT_TENANT_ID) {
            throw BizException.of(ErrorCode.PARAM_ERROR, "默认账套不允许删除");
        }
        Long currentTenant = TenantContext.getTenantId();
        if (currentTenant == null || currentTenant != DEFAULT_TENANT_ID) {
            throw BizException.of(ErrorCode.FORBIDDEN,
                    "租户删除是运营后台接口，只能在默认账套下调用");
        }
        if (!StringUtils.hasText(confirmCode) || !tenant.getCode().equalsIgnoreCase(confirmCode.trim())) {
            throw BizException.of(ErrorCode.PARAM_ERROR,
                    "删除不可恢复，请把租户编码「" + tenant.getCode() + "」原样输入确认");
        }

        List<String> tables = tenantScopedTables();
        int rows = 0;
        for (String table : tables) {
            rows += jdbcTemplate.update("delete from " + table + " where tenant_id = ?", id);
        }
        // 走 mapper.deleteById 会命中 @TableLogic 变成"打标记"，这里要的是彻底消失
        int removedTenant = jdbcTemplate.update("delete from sys_tenant where id = ?", id);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("code", tenant.getCode());
        result.put("name", tenant.getName());
        result.put("tables", tables.size());
        result.put("rows", rows);
        result.put("removed", removedTenant);
        return result;
    }

    /** 列出所有带 tenant_id 的表：用 JDBC 元数据取，H2 与 MySQL 同一套写法 */
    private List<String> tenantScopedTables() {
        DataSource dataSource = jdbcTemplate.getDataSource();
        if (dataSource == null) {
            throw new IllegalStateException("数据源未初始化");
        }
        List<String> tables = new ArrayList<>();
        try (Connection conn = dataSource.getConnection()) {
            DatabaseMetaData meta = conn.getMetaData();
            try (ResultSet rs = meta.getColumns(conn.getCatalog(), conn.getSchema(), "%", "tenant_id")) {
                while (rs.next()) {
                    String table = rs.getString("TABLE_NAME");
                    if (table == null || "sys_tenant".equalsIgnoreCase(table)) {
                        continue;
                    }
                    if (!tables.contains(table)) {
                        tables.add(table);
                    }
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("读取表结构失败：" + e.getMessage(), e);
        }
        return tables;
    }

    private long countOf(String table, Long tenantId) {
        Long n = jdbcTemplate.queryForObject(
                "select count(*) from " + table + " where tenant_id = ?", Long.class, tenantId);
        return n == null ? 0L : n;
    }

    @Data
    public static class TenantCreateRequest {
        private String code;
        private String name;
        private String plan;
        private String contactName;
        private String contactPhone;
        private LocalDateTime expireAt;
        /** 不填默认 admin */
        private String adminUsername;
        /** 不填默认 admin123，首次登录后强制修改 */
        private String adminPassword;
    }
}