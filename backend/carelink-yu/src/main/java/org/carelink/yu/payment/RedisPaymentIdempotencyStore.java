package org.carelink.yu.payment;

import java.time.Duration;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/** 真实环境使用 Redis 保存 24 小时请求重放结果。 */
@Component
@Profile("!demo")
class RedisPaymentIdempotencyStore implements PaymentIdempotencyStore {
    private static final String PREFIX = "carelink:yu:payment:idem:";

    private final StringRedisTemplate redis;

    RedisPaymentIdempotencyStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public String get(String key) {
        return redis.opsForValue().get(PREFIX + key);
    }

    @Override
    public void put(String key, String value, Duration ttl) {
        redis.opsForValue().set(PREFIX + key, value, ttl);
    }
}
