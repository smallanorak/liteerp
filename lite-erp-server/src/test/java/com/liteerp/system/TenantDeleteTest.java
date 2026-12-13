package com.liteerp.system;

import com.liteerp.common.context.TenantContext;
import com.liteerp.common.exception.BizException;
import com.liteerp.system.service.SysTenantService;
import com.liteerp.system.service.TenantProvisionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 租户删除的护栏。
 *
 * <p>删账套不可恢复，而且这是运维口子、不是客户功能，所以四件事必须成立：
 * 只能在默认账套下调、默认账套自己不能删、确认编码对不上不能删、真删时业务数据要一起清干净。</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class TenantDeleteTest {

    private static final long OPS_TENANT = 1L;

    @Autowired
    private SysTenantService tenantService;
    @Autowired
    private TenantProvisionService provisionService;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void actAsOps() {
        TenantContext.set(OPS_TENANT, 1L, "ops");
    }

    @AfterEach
    void clearContext() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("普通租户的管理员调不到删除接口")
    void rejectsNonOpsTenant() {
        String code = "T-DEL0-" + System.nanoTime();
        Long tenantId = provisionService.provision(code, "被保护租户", "STANDARD", null, null,
                "admin_del0", null);

        TenantContext.set(tenantId, 2L, "tenant-admin");
        assertThatThrownBy(() -> tenantService.delete(tenantId, code))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("运营后台接口");
        assertThat(count("select count(1) from sys_tenant where id = ?", tenantId)).isEqualTo(1L);
    }

    @Test
    @DisplayName("确认编码不匹配时拒绝删除")
    void rejectsWrongConfirmCode() {
        String code = "T-DEL1-" + System.nanoTime();
        Long tenantId = provisionService.provision(code, "删除护栏租户", "STANDARD", null, null,
                "admin_del1", null);

        assertThatThrownBy(() -> tenantService.delete(tenantId, "not-the-code"))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("原样输入确认");
        assertThat(count("select count(1) from sys_tenant where id = ?", tenantId)).isEqualTo(1L);
    }

    @Test
    @DisplayName("默认账套不允许删除")
    void rejectsDefaultTenant() {
        assertThatThrownBy(() -> tenantService.delete(1L, "demo"))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("默认账套不允许删除");
    }

    @Test
    @DisplayName("删除后账套与业务数据一并清空")
    void deletesTenantAndItsRows() {
        String code = "T-DEL2-" + System.nanoTime();
        Long tenantId = provisionService.provision(code, "待删租户", "STANDARD", "李四", "13900000001",
                "admin_del2", "Test@123456");

        // md_warehouse.id 不是自增列（真实写入由 MyBatis-Plus 发号），测试里自己给一个
        jdbc.update("insert into md_warehouse(id, tenant_id, code, name) values (?, ?, ?, ?)",
                System.nanoTime(), tenantId, "WH-DEL", "待删仓");
        long before = count("select count(1) from sys_user where tenant_id = ?", tenantId);
        assertThat(before).isPositive();

        Map<String, Object> result = tenantService.delete(tenantId, code);

        assertThat(result.get("code")).isEqualTo(code);
        assertThat(((Number) result.get("rows")).longValue()).isPositive();
        assertThat(count("select count(1) from sys_tenant where id = ?", tenantId)).isZero();
        assertThat(count("select count(1) from sys_user where tenant_id = ?", tenantId)).isZero();
        assertThat(count("select count(1) from md_warehouse where tenant_id = ?", tenantId)).isZero();
    }

    private long count(String sql, Object arg) {
        Long n = jdbc.queryForObject(sql, Long.class, arg);
        return n == null ? 0L : n;
    }
}