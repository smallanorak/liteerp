package com.liteerp.faq;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 单实例内存计数。
 *
 * <p>键里带日期，跨天自然失效；超过一定规模时按当天后缀清理昨天以前的行，
 * 避免长期运行把内存耗在历史计数器上。</p>
 */
public class MemoryCsQuotaStore implements CsQuotaStore {

    private final Map<String, AtomicInteger> counters = new ConcurrentHashMap<>();

    @Override
    public int usedToday(long tenantId, CsSubject subject) {
        String day = today().toString();
        evictStaleDays(day);
        AtomicInteger counter = counters.get(key(tenantId, subject, day));
        return counter == null ? 0 : counter.get();
    }

    @Override
    public boolean tryConsume(long tenantId, CsSubject subject, int limit) {
        if (limit <= 0) {
            return true;
        }
        String day = today().toString();
        evictStaleDays(day);
        AtomicInteger counter = counters.computeIfAbsent(key(tenantId, subject, day), k -> new AtomicInteger());
        while (true) {
            int used = counter.get();
            if (used >= limit) {
                return false;
            }
            if (counter.compareAndSet(used, used + 1)) {
                return true;
            }
        }
    }

    @Override
    public void clear() {
        counters.clear();
    }

    @Override
    public String name() {
        return "memory";
    }

    private static String key(long tenantId, CsSubject subject, String day) {
        return tenantId + ":" + subject.key() + ":" + day;
    }

    private void evictStaleDays(String today) {
        if (counters.size() < 2000) {
            return;
        }
        counters.keySet().removeIf(key -> !key.endsWith(":" + today));
    }
}
