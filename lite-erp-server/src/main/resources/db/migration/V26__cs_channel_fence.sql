-- ============================================================
-- 智能客服（轻量批）：通道围栏 + 敏感词 + 权限码
--
-- 背景：助手已经能对接 FAQ Platform，但"谁能用、什么时段用、一分钟问几次、
-- 哪些词不许问"全写死在 yml 里，运营改一次要发版。这里把三件事落库：
-- 1. 通道围栏（sys_cs_channel_fence）：一个通道一行，逐条可短路；
-- 2. 敏感词（sys_cs_sensitive_word）：租户自定义词，内置词仍留代码兜底；
-- 3. 话术表补两列（分类、渠道），匹配逻辑不变。
--
-- 设计取舍：
-- 1. 服务时段用 varchar(5) 存 "HH:mm"，不用 TIME 类型：H2(MODE=MySQL) 与 MySQL
--    对 java.sql.Time 的映射不一致，字符串对前端最直观，也省掉一层转换。
-- 2. 围栏默认行由代码 ensureDefaults() 惰性创建，不在迁移里按租户灌行：
--    避免用 max(id)+n 造 ID，也保证以后开通新租户自动带上。
-- 3. 敏感词 word 列入库前已归一化（小写、去空白与 *-_·.），唯一索引带
--    channel_scope，同一词可以"站内拦截、对外放行"。
-- 4. 权限码只给 ADMIN：客服配置是管理职能，不给业务角色。
-- ============================================================

create table sys_cs_channel_fence (
    id              bigint       not null primary key,
    tenant_id       bigint       not null,
    channel         varchar(32)  not null,
    enabled         tinyint      default 1,
    require_login   tinyint      default 1,
    allowed_roles   varchar(255) default '',
    service_from    varchar(5),
    service_to      varchar(5),
    user_per_minute int          default 20,
    user_per_day    int          default 300,
    max_rounds      int          default 0,
    allow_remote    tinyint      default 1,
    allow_stream    tinyint      default 1,
    allow_feedback  tinyint      default 1,
    fence_reply     varchar(500),
    remark          varchar(255),
    created_at      datetime,
    updated_at      datetime,
    created_by      bigint,
    updated_by      bigint,
    deleted         tinyint      default 0
);
create unique index uk_cs_fence on sys_cs_channel_fence (tenant_id, channel);

create table sys_cs_sensitive_word (
    id            bigint       not null primary key,
    tenant_id     bigint       not null,
    word          varchar(64)  not null,
    display_word  varchar(128) not null,
    category      varchar(16)  not null,
    action        varchar(8)   not null,
    scope         varchar(8)   not null default 'BOTH',
    channel_scope varchar(255) not null default '',
    reply         varchar(500),
    source        varchar(16)  not null default 'TENANT',
    enabled       tinyint      default 1,
    remark        varchar(255),
    created_at    datetime,
    updated_at    datetime,
    created_by    bigint,
    updated_by    bigint,
    deleted       tinyint      default 0
);
create unique index uk_cs_word on sys_cs_sensitive_word (tenant_id, word, channel_scope);
create index idx_cs_word_tenant on sys_cs_sensitive_word (tenant_id, enabled, category);

-- 话术表补列：分类给运营分组，渠道留空表示全部通道
alter table sys_faq_phrase add column category varchar(32) default '';
alter table sys_faq_phrase add column channel_scope varchar(255) default '';

-- 权限字典：智能客服菜单 + 配置动作。
-- 主键沿用 V18 的做法按当前最大值顺延，空库与存量库都能跑。
insert into sys_permission (id, tenant_id, code, name, module, type, sort_no, created_at, updated_at, deleted)
select b.base + t.rn, 1, t.code, t.name, t.module, t.type, t.sort_no, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
from (select coalesce(max(id), 0) as base from sys_permission) b
cross join (
    select 1 as rn, 'menu:cs' as code, '智能客服' as name, '客服' as module, 'MENU' as type, 85 as sort_no
    union all select 2, 'cs:setting', '客服配置', '客服', 'ACTION', 365
) t
where not exists (select 1 from sys_permission p where p.tenant_id = 1 and p.code = t.code);
