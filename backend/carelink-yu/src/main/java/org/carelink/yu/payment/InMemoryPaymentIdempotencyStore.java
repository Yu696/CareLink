package org.carelink.yu.payment;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** demo 模式没有 Redis 时的进程内实现，重启即清空。 */
@Component
@Profile("demo")
class InMemoryPaymentIdempotencyStore implements PaymentIdempotencyStore {
    private record Entry(String value, Instant expiresAt) {}

    private final ConcurrentHashMap<String, Entry> data = new ConcurrentHashMap<>();

    @Override
    public String get(String key) {
        Entry entry = data.get(key);
        if (entry == null) return null;
        if (!entry.expiresAt().isAfter(Instant.now())) {
            data.remove(key, entry);
            return null;
        }
        return entry.value();
    }

    @Override
    public void put(String key, String value, Duration ttl) {
        Instant now = Instant.now();
        data.values().removeIf(entry -> !entry.expiresAt().isAfter(now));
        data.put(key, new Entry(value, now.plus(ttl)));
    }
}
