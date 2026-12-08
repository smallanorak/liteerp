package com.liteerp.faq;

import java.time.LocalDate;

/**
 * 日额度存储。默认内存，单实例够用；{@code liteerp.cs.quota.store=jdbc} 时换数据库，
 * 多实例共用一个计数，重启也不清零。
 *
 * <p>判断与扣减必须是同一个原子操作：先读再写会在并发下超发，
 * 所以接口只暴露 {@link #tryConsume}，不提供"读完之后再加一"的组合。</p>
 */
public interface CsQuotaStore {

    /** 今天已用次数；无记录返回 0。 */
    int usedToday(long tenantId, CsSubject subject);

    /**
     * 尝试扣一次额度。
     *
     * @return 还有额度并已扣减返回 true；已达上限返回 false
     */
    boolean tryConsume(long tenantId, CsSubject subject, int limit);

    /** 清空计数：配置变更或测试用。 */
    void clear();

    /** 存储名，状态接口与启动日志用。 */
    String name();

    /** 今天日期，便于实现类统一口径。 */
    default LocalDate today() {
        return LocalDate.now();
    }
}
