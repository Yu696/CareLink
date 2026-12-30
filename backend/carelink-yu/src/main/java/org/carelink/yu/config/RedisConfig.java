package org.carelink.yu.config;

import java.time.Duration;
import org.carelink.yu.auth.SessionStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;

@Configuration
@Profile("!demo")
public class RedisConfig {
    @Bean
    SessionStore sessions(StringRedisTemplate redis) {
        return new SessionStore() {
            private static final String PREFIX = "carelink:yu:session:";

            public void put(String id, String version, Duration ttl) {
                redis.opsForValue().set(PREFIX + id, version, ttl);
            }
            public String get(String id) { return redis.opsForValue().get(PREFIX + id); }
            public String take(String id) { return redis.opsForValue().getAndDelete(PREFIX + id); }
            public void remove(String id) { redis.delete(PREFIX + id); }
        };
    }
}
