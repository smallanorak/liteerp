-- ============================================================
-- 智能客服：对外接入凭据
--
-- 外部系统用 X-CS-Key 调 /api/cs/openapi/ask。库里只存 SHA-256，
-- 明文只在新建/轮换的响应里出现一次；前缀单独存一列供列表辨认。
--
-- 设计取舍：
-- 1. key_hash 唯一：同一个密钥不可能同时属于两个租户；吊销用 deleted 软删，
--    历史调用日志仍能按 id 对上。
-- 2. expires_at 允许为空：内部系统对接常常不设期限，强制填会逼着运维随便写一个。
-- 3. 这张表不参与租户拦截器：鉴权发生在 TenantContext 建立之前，查询必须能跨租户按哈希命中。
-- ============================================================

create table sys_cs_openapi_client (
    id           bigint       not null primary key,
    tenant_id    bigint       not null,
    name         varchar(64)  not null,
    key_prefix   varchar(16)  not null,
    key_hash     varchar(64)  not null,
    enabled      tinyint      default 1,
    expires_at   datetime,
    last_used_at datetime,
    created_at   datetime,
    created_by   bigint,
    deleted      tinyint      default 0
);
create unique index uk_cs_openapi_key on sys_cs_openapi_client (key_hash);
create index idx_cs_openapi_tenant on sys_cs_openapi_client (tenant_id, deleted);
