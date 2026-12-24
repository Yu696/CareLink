package org.carelink.yu.payment;

import java.time.Duration;

/** 跨组写接口 24 小时请求重放存储（Redis 或 demo 内存实现）。 */
public interface PaymentIdempotencyStore {
    String get(String key);

    void put(String key, String value, Duration ttl);
}
