package com.carelink.li.service;

import org.junit.jupiter.api.Test;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class ExamOperationLocksTest {
    @Test
    void failedCallAllowsRetry() {
        var locks = new ExamOperationLocks<String>();
        assertThrows(IllegalStateException.class, () -> locks.run("key", () -> { throw new IllegalStateException(); }));
        assertEquals("ok", locks.run("key", () -> "ok"));
    }

    @Test
    void sameTaskIsSerialized() throws Exception {
        var locks = new ExamOperationLocks<Long>();
        var active = new AtomicInteger();
        var peak = new AtomicInteger();
        try (var pool = Executors.newFixedThreadPool(8)) {
            var start = new CountDownLatch(1);
            var jobs = IntStream.range(0, 100).mapToObj(n -> pool.submit(() -> {
                start.await();
                return locks.run(701L, () -> {
                    peak.accumulateAndGet(active.incrementAndGet(), Math::max);
                    Thread.yield();
                    active.decrementAndGet();
                    return n;
                });
            })).toList();
            start.countDown();
            for (var job : jobs) job.get(5,TimeUnit.SECONDS);
            assertEquals(1,peak.get());
        }
    }

    @Test
    void differentTasksDoNotBlockOneAnother() throws Exception {
        var locks = new ExamOperationLocks<Long>();
        var entered = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            try {
                var a = pool.submit(() -> locks.run(1L, () -> {
                    entered.countDown();
                    try {
                        return finish.await(5,TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        throw new AssertionError(e);
                    }
                }));
                assertTrue(entered.await(3,TimeUnit.SECONDS));
                assertEquals("done",pool.submit(() -> locks.run(2L, () -> "done")).get(3,TimeUnit.SECONDS));
                finish.countDown();
                assertTrue(a.get(3,TimeUnit.SECONDS));
            } finally {
                finish.countDown();
            }
        }
    }
}
