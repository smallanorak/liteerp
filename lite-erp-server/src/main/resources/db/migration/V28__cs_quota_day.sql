-- ============================================================
-- 智能客服：多实例共享日额度
--
-- 默认仍走内存（liteerp.cs.quota.store=memory），只有多实例部署才切 jdbc。
-- 表按"租户 + 主体类型 + 主体 id + 日期"一行，主体类型区分登录用户与对外凭据，
-- 避免外部调用全部落进 USER:0 一个桶。
--
-- 扣减由带 used < limit 条件的 UPDATE 完成，不依赖应用层锁；
-- 7 天前的行由写入方顺手清理，不另设定时任务。
-- ============================================================

create table sys_cs_quota_day (
    tenant_id    bigint      not null,
    subject_type varchar(16) not null,
    subject_id   bigint      not null,
    quota_day    date        not null,
    used         int         not null default 0,
    primary key (tenant_id, subject_type, subject_id, quota_day)
);
