package com.liteerp.faq;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class CsQuotaStoreTest {

    @Test
    void 不同主体各算各的额度() {
        MemoryCsQuotaStore store = new MemoryCsQuotaStore();
        assertThat(store.tryConsume(1L, CsSubject.user(7L), 2)).isTrue();
        assertThat(store.tryConsume(1L, CsSubject.user(7L), 2)).isTrue();
        assertThat(store.tryConsume(1L, CsSubject.user(7L), 2)).isFalse();

        // 同一租户下的另一把凭据不受这个用户额度影响
        assertThat(store.tryConsume(1L, CsSubject.openapi(7L), 2)).isTrue();
        assertThat(store.tryConsume(2L, CsSubject.user(7L), 2)).isTrue();
        assertThat(store.usedToday(1L, CsSubject.user(7L))).isEqualTo(2);
    }

    @Test
    void 并发扣减不会超发() throws Exception {
        MemoryCsQuotaStore store = new MemoryCsQuotaStore();
        int threads = 20;
        int limit = 5;
        AtomicInteger accepted = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        for (int i = 0; i < threads; i++) {
            pool.execute(() -> {
                try {
                    start.await();
                    if (store.tryConsume(1L, CsSubject.user(9L), limit)) {
                        accepted.incrementAndGet();
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        pool.shutdownNow();
        assertThat(accepted.get()).isEqualTo(limit);
        assertThat(store.usedToday(1L, CsSubject.user(9L))).isEqualTo(limit);
    }

    @Test
    void 不限额时不写计数() {
        MemoryCsQuotaStore store = new MemoryCsQuotaStore();
        assertThat(store.tryConsume(1L, CsSubject.user(3L), 0)).isTrue();
        assertThat(store.usedToday(1L, CsSubject.user(3L))).isZero();
    }
}
