package com.liteerp.system.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 租户开通与初始化。
 *
 * <p>一个租户被创建出来，必须同时具备：内置角色、角色默认授权、一个能登录的管理员。
 * 少任何一样，"开通"就是一句空话——用户登录进去看到空白菜单，比登录失败更糟。</p>
 *
 * <p>默认授权矩阵按真实岗位切：仓管能出入库但不能核销，会计能核销但不能改档案，
 * 采购员看不到往来账。红冲默认只给管理员，因为它是"撤销一张已经动过库存的单据"。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TenantProvisionService {

    /** 管理员默认拿到全部权限码。新增权限码时只改这一处。 */
    private static final List<String> ADMIN_PERMISSIONS = List.of(
            "menu:dashboard", "menu:masterdata", "menu:purchase", "menu:sales",
            "menu:inventory", "menu:finance", "menu:system", "menu:workflow", "menu:staff",
            "md:edit", "pur:order", "pur:receipt", "pur:reverse", "pur:return",
            "sal:order", "sal:shipment", "sal:reverse", "sal:return",
            "sal:price-override", "sal:credit-override",
            "inv:view", "inv:adjust", "inv:transfer",
            "fin:view", "fin:settle", "fin:reverse", "fin:opening", "fin:invoice",
            "rpt:view", "sys:user", "sys:role", "sys:audit", "sys:setting", "sys:tenant",
            "wf:submit", "wf:approve", "wf:config", "sys:employee", "sys:dept",
            "menu:cs", "cs:setting");

    /**
     * 内置角色模板。
     *
     * <p>{@code dataScope} 必须显式给出：sys_role.data_scope 的列默认值是 SELF，
     * 早先这里只插 code/name/remark，新建租户（或补建角色）拿到的部门经理就是 SELF，
     * 结果是能进组织架构却只看得到自己。存量库由 V23 回填。</p>
     */
    private static final record RoleTemplate(String code, String name, String remark, String dataScope,
                                             List<String> permissions) {
    }

    private static final List<RoleTemplate> ROLE_TEMPLATES = List.of(
            new RoleTemplate("ADMIN", "系统管理员", "全部权限", "ALL", ADMIN_PERMISSIONS),
            new RoleTemplate("PURCHASER", "采购员", "采购、供应商", "SELF", List.of(
                    "menu:dashboard", "menu:masterdata", "menu:purchase", "menu:inventory",
                    "md:edit", "pur:order", "pur:receipt", "pur:return", "inv:view", "rpt:view")),
            new RoleTemplate("SALES", "销售员", "销售、客户", "SELF", List.of(
                    "menu:dashboard", "menu:masterdata", "menu:sales", "menu:inventory",
                    "md:edit", "sal:order", "sal:shipment", "sal:return", "inv:view", "fin:view", "rpt:view")),
            new RoleTemplate("WAREHOUSE", "仓管员", "库存、出入库", "SELF", List.of(
                    "menu:dashboard", "menu:purchase", "menu:sales", "menu:inventory",
                    "pur:receipt", "sal:shipment", "inv:view", "inv:adjust", "inv:transfer")),
            new RoleTemplate("FINANCE", "财务", "往来账、收付款、发票", "ALL", List.of(
                    "menu:dashboard", "menu:masterdata", "menu:finance", "menu:inventory",
                    "md:edit", "fin:view", "fin:settle", "fin:reverse", "fin:opening", "fin:invoice",
                    "inv:view", "rpt:view")),
            // 部门经理：看单据、批单据，不改基础档案。审批人角色不给 override 码，
            // 否则"超信用放行"又变成一个谁都能点的按钮
            new RoleTemplate("DEPT_MANAGER", "部门经理", "本部门审批与人员维护", "DEPT", List.of(
                    "menu:dashboard", "menu:purchase", "menu:sales", "menu:inventory", "menu:workflow", "menu:staff",
                    "wf:submit", "wf:approve", "inv:view", "fin:view", "rpt:view", "sys:employee")),
            // 普通员工：能提单、能看自己的审批进度，不能审批、不能改单
            new RoleTemplate("STAFF", "普通员工", "提单与查询", "SELF", List.of(
                    "menu:dashboard", "menu:purchase", "menu:sales", "menu:inventory", "menu:workflow",
                    "pur:order", "sal:order", "wf:submit", "inv:view")),
            // 演示/访客账号专用：能浏览所有页面和报表，但没有任何写权限，避免演示站被改坏
            new RoleTemplate("VIEWER", "演示访客", "只读浏览，不能修改任何数据", "SELF", List.of(
                    "menu:dashboard", "menu:masterdata", "menu:purchase", "menu:sales",
                    "menu:inventory", "menu:finance", "menu:system",
                    "rpt:view", "inv:view", "fin:view", "sys:audit")));

    /**
     * 新租户的标准部门树：总部 + 四个职能子部门。
     *
     * <p>统一成两级而不是平铺，是因为审批「部门主管」节点要沿部门树往上找负责人，
     * 数据范围的 DEPT 也是按子树算的；部门全挂在根级时，"总部负责人"看不到任何一个部门，
     * 上级代批也上探不到人。</p>
     */
    private static final record DeptTemplate(String code, String name, int sortNo) {
    }

    private static final DeptTemplate DEPT_ROOT = new DeptTemplate("HQ", "总部", 10);

    private static final List<DeptTemplate> DEPT_CHILDREN = List.of(
            new DeptTemplate("SAL", "销售部", 20),
            new DeptTemplate("PUR", "采购部", 30),
            new DeptTemplate("WH", "仓储部", 40),
            new DeptTemplate("FIN", "财务部", 50));

    /**
     * 流程模板。销售单多一道财务复核，确认信用额度与回款条件；
     * 复核人按角色（FINANCE）而不是指定某个人，换会计不用改流程。
     */
    private static final record NodeTemplate(int seqNo, String name, String operatorType,
                                             String operatorValue, String operatorLabel) {
    }

    private static final record WfTemplate(String code, String name, String bizType, String remark,
                                           List<NodeTemplate> nodes) {
    }

    private static final List<WfTemplate> WF_TEMPLATES = List.of(
            new WfTemplate("WF-PUR-ORDER", "采购订单审批", "PUR_ORDER",
                    "默认单节点：申请人所在部门经理审批",
                    List.of(new NodeTemplate(1, "部门经理审批", "DEPT_MANAGER", null, "申请人所在部门负责人"))),
            new WfTemplate("WF-SAL-ORDER", "销售订单审批", "SAL_ORDER",
                    "两级：部门经理 → 财务复核（确认信用额度与回款条件）",
                    List.of(new NodeTemplate(1, "部门经理审批", "DEPT_MANAGER", null, "申请人所在部门负责人"),
                            new NodeTemplate(2, "财务复核", "ROLE", "FINANCE", "角色：财务"))));

    private final JdbcTemplate jdbcTemplate;
    private final PasswordEncoder passwordEncoder;

    /**
     * 保证某个租户具备内置角色与默认授权。可重复执行：
     * 角色已存在的跳过，管理员权限只做"补齐"，不覆盖手工调整。
     */
    @Transactional(rollbackFor = Exception.class)
    public void ensureBase(long tenantId) {
        ensureRoles(tenantId);
        ensurePermissionDict(tenantId);
        ensureRolePermissions(tenantId);
        ensureDeptTree(tenantId);
        ensureWorkflow(tenantId);
    }

    /**
     * 部门树只给"一个部门都没有"的租户建，已有组织的租户一行都不动。
     * 存量租户的平铺结构由运维脚本按需升级，不在迁移里强行改客户数据。
     */
    private void ensureDeptTree(long tenantId) {
        Long count = jdbcTemplate.queryForObject(
                "select count(1) from sys_dept where tenant_id = ? and deleted = 0", Long.class, tenantId);
        if (count != null && count > 0) {
            return;
        }
        Long rootId = nextId("sys_dept");
        jdbcTemplate.update("""
                        insert into sys_dept(id, tenant_id, parent_id, code, name, sort_no, status,
                                             created_at, updated_at, deleted)
                        values(?,?,?,?,?,?,?,?,?,0)
                        """,
                rootId, tenantId, 0L, DEPT_ROOT.code(), DEPT_ROOT.name(), DEPT_ROOT.sortNo(), 1,
                LocalDateTime.now(), LocalDateTime.now());
        for (DeptTemplate dept : DEPT_CHILDREN) {
            jdbcTemplate.update("""
                            insert into sys_dept(id, tenant_id, parent_id, code, name, sort_no, status,
                                                 created_at, updated_at, deleted)
                            values(?,?,?,?,?,?,?,?,?,0)
                            """,
                    nextId("sys_dept"), tenantId, rootId, dept.code(), dept.name(), dept.sortNo(), 1,
                    LocalDateTime.now(), LocalDateTime.now());
        }
        log.info("租户 {} 已建标准部门树（总部 + {} 个职能部）", tenantId, DEPT_CHILDREN.size());
    }

    /**
     * 默认审批流随开通一起下发。
     *
     * <p>流程定义只按 bizType 建一条；已经有同类型流程的租户跳过，
     * 不动管理员改过的节点——补节点是发布脚本/迁移的事，不是每次开通都重写。</p>
     */
    private void ensureWorkflow(long tenantId) {
        for (WfTemplate template : WF_TEMPLATES) {
            Long exists = jdbcTemplate.queryForObject(
                    "select count(1) from wf_definition where tenant_id = ? and biz_type = ?",
                    Long.class, tenantId, template.bizType());
            if (exists != null && exists > 0) {
                continue;
            }
            long defId = nextId("wf_definition");
            jdbcTemplate.update("""
                            insert into wf_definition(id, tenant_id, code, name, biz_type, min_amount, enabled,
                                                      remark, created_at, updated_at, deleted)
                            values(?,?,?,?,?,?,?,?,?,?,0)
                            """,
                    defId, tenantId, template.code(), template.name(), template.bizType(), 0, 1,
                    template.remark(), LocalDateTime.now(), LocalDateTime.now());
            for (NodeTemplate node : template.nodes()) {
                jdbcTemplate.update("""
                                insert into wf_node(id, tenant_id, def_id, seq_no, name, operator_type,
                                                    operator_value, operator_label, approve_mode,
                                                    created_at, updated_at, deleted)
                                values(?,?,?,?,?,?,?,?,?,?,?,0)
                                """,
                        nextId("wf_node"), tenantId, defId, node.seqNo(), node.name(), node.operatorType(),
                        node.operatorValue(), node.operatorLabel(), "ANY",
                        LocalDateTime.now(), LocalDateTime.now());
            }
            log.info("租户 {} 已下发默认流程 {}（{} 个节点）", tenantId, template.name(), template.nodes().size());
        }
    }

    /**
     * 权限字典按租户各存一份，但字典本身只有租户 1 那一份是"源码"。
     *
     * <p>之前新开通的租户没有任何 sys_permission 行，角色授权那一步只能逐条
     * "权限码不存在，跳过"，结果就是新租户登录进去什么都不能点。
     * 这里以租户 1 为模板补齐缺的权限码，以后新增权限码也只改迁移文件。</p>
     */
    private void ensurePermissionDict(long tenantId) {
        if (tenantId == 1L) {
            return;
        }
        List<String> missing = jdbcTemplate.query("""
                        select p.code from sys_permission p
                        where p.tenant_id = 1 and p.deleted = 0
                          and not exists (select 1 from sys_permission x
                                          where x.tenant_id = ? and x.code = p.code)
                        """,
                (rs, i) -> rs.getString(1), tenantId);
        for (String code : missing) {
            jdbcTemplate.update("""
                            insert into sys_permission(id, tenant_id, code, name, module, type, sort_no,
                                                       created_at, updated_at, deleted)
                            select ?, ?, p.code, p.name, p.module, p.type, p.sort_no, ?, ?, 0
                            from sys_permission p
                            where p.tenant_id = 1 and p.code = ? and p.deleted = 0
                            """,
                    nextId("sys_permission"), tenantId, LocalDateTime.now(), LocalDateTime.now(), code);
        }
        if (!missing.isEmpty()) {
            log.info("租户 {} 补齐 {} 条权限字典", tenantId, missing.size());
        }
    }

    /**
     * 开通新租户：写 sys_tenant、内置角色、默认授权、管理员账号。
     *
     * @return 新租户 id
     */
    @Transactional(rollbackFor = Exception.class)
    public Long provision(String code, String name, String plan, String contactName, String contactPhone,
                          String adminUsername, String adminPassword) {
        Long exists = jdbcTemplate.queryForObject(
                "select count(1) from sys_tenant where code = ?", Long.class, code);
        if (exists != null && exists > 0) {
            throw com.liteerp.common.exception.BizException.of(
                    com.liteerp.common.exception.ErrorCode.PARAM_ERROR, "租户编码已存在：" + code);
        }
        Long tenantId = nextId("sys_tenant");
        jdbcTemplate.update("""
                        insert into sys_tenant(id, code, name, status, plan, contact_name, contact_phone,
                                               created_at, updated_at, deleted)
                        values(?,?,?,?,?,?,?,?,?,0)
                        """,
                tenantId, code, name, 1, plan == null ? "STANDARD" : plan, contactName, contactPhone,
                LocalDateTime.now(), LocalDateTime.now());

        ensureBase(tenantId);
        ensureAdmin(tenantId, adminUsername, adminPassword);
        log.info("已开通租户 {}（id={}，管理员 {}）", code, tenantId, adminUsername);
        return tenantId;
    }

    private void ensureRoles(long tenantId) {
        for (RoleTemplate template : ROLE_TEMPLATES) {
            Long count = jdbcTemplate.queryForObject(
                    "select count(1) from sys_role where tenant_id = ? and code = ?",
                    Long.class, tenantId, template.code());
            if (count != null && count > 0) {
                continue;
            }
            jdbcTemplate.update("""
                            insert into sys_role(id, tenant_id, code, name, remark, data_scope,
                                                 created_at, updated_at, deleted)
                            values(?,?,?,?,?,?,?,?,0)
                            """,
                    nextId("sys_role"), tenantId, template.code(), template.name(), template.remark(),
                    template.dataScope(), LocalDateTime.now(), LocalDateTime.now());
        }
    }

    private void ensureRolePermissions(long tenantId) {
        for (RoleTemplate template : ROLE_TEMPLATES) {
            List<Long> roleIds = jdbcTemplate.query(
                    "select id from sys_role where tenant_id = ? and code = ? and deleted = 0",
                    (rs, i) -> rs.getLong(1), tenantId, template.code());
            if (roleIds.isEmpty()) {
                continue;
            }
            Long roleId = roleIds.get(0);

            // 非管理员角色：只在"从未授权"时灌默认值，绝不复原管理员手工删掉的权限。
            if (!"ADMIN".equals(template.code())) {
                Long granted = jdbcTemplate.queryForObject(
                        "select count(1) from sys_role_permission where tenant_id = ? and role_id = ? and deleted = 0",
                        Long.class, tenantId, roleId);
                if (granted != null && granted > 0) {
                    continue;
                }
            }

            int added = 0;
            for (String code : template.permissions()) {
                List<Long> permIds = jdbcTemplate.query(
                        "select id from sys_permission where tenant_id = ? and code = ? and deleted = 0",
                        (rs, i) -> rs.getLong(1), tenantId, code);
                if (permIds.isEmpty()) {
                    log.warn("权限码 {} 不存在，跳过（迁移可能未执行到最新版本）", code);
                    continue;
                }
                Long owned = jdbcTemplate.queryForObject("""
                                select count(1) from sys_role_permission
                                where tenant_id = ? and role_id = ? and permission_id = ? and deleted = 0
                                """, Long.class, tenantId, roleId, permIds.get(0));
                if (owned != null && owned > 0) {
                    continue;
                }
                jdbcTemplate.update("""
                                insert into sys_role_permission(id, tenant_id, role_id, permission_id,
                                                               created_at, updated_at, deleted)
                                values(?,?,?,?,?,?,0)
                                """,
                        nextId("sys_role_permission"), tenantId, roleId, permIds.get(0),
                        LocalDateTime.now(), LocalDateTime.now());
                added++;
            }
            if (added > 0) {
                log.info("租户 {} 角色 {} 补充 {} 项授权", tenantId, template.code(), added);
            }
        }
    }

    private void ensureAdmin(long tenantId, String username, String rawPassword) {
        String name = username == null || username.isBlank() ? "admin" : username.trim();
        Long count = jdbcTemplate.queryForObject(
                "select count(1) from sys_user where tenant_id = ? and username = ?", Long.class, tenantId, name);
        if (count != null && count > 0) {
            return;
        }
        String password = rawPassword == null || rawPassword.isBlank() ? "admin123" : rawPassword;
        // 回落到内置默认口令时，强制该账号首次登录改密：开通接口漏传密码不该变成长期弱口令
        int mustChange = rawPassword == null || rawPassword.isBlank() ? 1 : 0;
        Long userId = nextId("sys_user");
        jdbcTemplate.update("""
                        insert into sys_user(id, tenant_id, username, password, real_name, status, is_admin,
                                             must_change_pwd, created_at, updated_at, deleted)
                        values(?,?,?,?,?,?,?,?,?,?,0)
                        """,
                userId, tenantId, name, passwordEncoder.encode(password), "系统管理员", 1, 1, mustChange,
                LocalDateTime.now(), LocalDateTime.now());

        Long adminRoleId = jdbcTemplate.queryForObject(
                "select id from sys_role where tenant_id = ? and code = 'ADMIN'", Long.class, tenantId);
        jdbcTemplate.update("""
                        insert into sys_user_role(id, tenant_id, user_id, role_id, created_at, updated_at, deleted)
                        values(?,?,?,?,?,?,0)
                        """,
                nextId("sys_user_role"), tenantId, userId, adminRoleId,
                LocalDateTime.now(), LocalDateTime.now());
    }

    private Long nextId(String table) {
        Long max = jdbcTemplate.queryForObject("select coalesce(max(id), 0) from " + table, Long.class);
        return (max == null ? 0L : max) + 1;
    }
}
