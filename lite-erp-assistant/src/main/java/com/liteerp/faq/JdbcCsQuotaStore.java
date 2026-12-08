package com.liteerp.faq;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Date;
import java.time.LocalDate;
import java.util.List;

/**
 * 数据库日额度：多实例共用一张表，重启不清零。
 *
 * <p>扣减靠一条带 {@code used < ?} 条件的 UPDATE 完成：并发的两个请求只有一个能把
 * 行从 limit-1 改到 limit，另一个 0 行受影响。没有行时插入 {@code used=1}，
 * 撞唯一键说明别的实例刚插进去，回到 UPDATE 再试一次——仍失败才算额度用完。</p>
 *
 * <p>数据库不可用时退回进程内计数并记 WARN：宁可暂时按单实例限流，也不要把问答
 * 整条链路拖死。</p>
 */
public class JdbcCsQuotaStore implements CsQuotaStore {

    private static final Logger log = LoggerFactory.getLogger(JdbcCsQuotaStore.class);

    private static final String UPDATE_SQL = """
            update sys_cs_quota_day
               set used = used + 1
             where tenant_id = ? and subject_type = ? and subject_id = ? and quota_day = ? and used < ?
            """;

    private static final String INSERT_SQL = """
            insert into sys_cs_quota_day (tenant_id, subject_type, subject_id, quota_day, used)
            values (?, ?, ?, ?, 1)
            """;

    private static final String SELECT_SQL = """
            select used from sys_cs_quota_day
             where tenant_id = ? and subject_type = ? and subject_id = ? and quota_day = ?
            """;

    private static final String CLEAN_SQL = "delete from sys_cs_quota_day where quota_day < ?";

    private final JdbcTemplate jdbcTemplate;
    private final MemoryCsQuotaStore fallback = new MemoryCsQuotaStore();

    public JdbcCsQuotaStore(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public int usedToday(long tenantId, CsSubject subject) {
        try {
            List<Integer> rows = jdbcTemplate.queryForList(SELECT_SQL, Integer.class,
                    tenantId, subject.type(), subject.id(), Date.valueOf(today()));
            return rows.isEmpty() || rows.get(0) == null ? 0 : rows.get(0);
        } catch (DataAccessException ex) {
            log.warn("[cs] 读取日额度失败，本次按内存计数：{}", ex.getMessage());
            return fallback.usedToday(tenantId, subject);
        }
    }

    @Override
    public boolean tryConsume(long tenantId, CsSubject subject, int limit) {
        if (limit <= 0) {
            return true;
        }
        LocalDate day = today();
        Date sqlDay = Date.valueOf(day);
        try {
            if (update(tenantId, subject, sqlDay, limit)) {
                return true;
            }
            try {
                jdbcTemplate.update(INSERT_SQL, tenantId, subject.type(), subject.id(), sqlDay);
                cleanup(day);
                return true;
            } catch (DuplicateKeyException duplicate) {
                // 另一个实例抢先插了行：回到 UPDATE，仍改不动就是真的到上限
                return update(tenantId, subject, sqlDay, limit);
            }
        } catch (DataAccessException ex) {
            log.warn("[cs] 日额度扣减失败，本次退回内存计数：{}", ex.getMessage());
            return fallback.tryConsume(tenantId, subject, limit);
        }
    }

    @Override
    public void clear() {
        fallback.clear();
        try {
            jdbcTemplate.update("delete from sys_cs_quota_day");
        } catch (DataAccessException ex) {
            log.warn("[cs] 清空数据库额度失败：{}", ex.getMessage());
        }
    }

    @Override
    public String name() {
        return "jdbc";
    }

    private boolean update(long tenantId, CsSubject subject, Date day, int limit) {
        return jdbcTemplate.update(UPDATE_SQL, tenantId, subject.type(), subject.id(), day, limit) > 0;
    }

    /** 顺手清掉 7 天前的行：每新建一行执行一次，比定时任务轻。 */
    private void cleanup(LocalDate day) {
        try {
            jdbcTemplate.update(CLEAN_SQL, Date.valueOf(day.minusDays(7)));
        } catch (DataAccessException ex) {
            log.debug("[cs] 清理历史额度失败：{}", ex.getMessage());
        }
    }
}
