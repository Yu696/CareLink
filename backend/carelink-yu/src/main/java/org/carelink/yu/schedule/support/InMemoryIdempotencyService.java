package org.carelink.yu.schedule.support;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.carelink.yu.auth.LoginUser;
import org.carelink.yu.auth.SecurityUtils;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * 单实例内存版幂等实现（本地开发/测试用）。重启后失效；多实例部署需替换为公共组件或持久化实现。
 */
@Service
public class InMemoryIdempotencyService implements IdempotencyService {

    private static final Duration TTL = Duration.ofHours(24);
    private static final String NULL_SENTINEL = "null";

    private final ObjectMapper objectMapper = JsonMapper.builder().findAndAddModules().build();
    private final Map<String, Entry> store = new ConcurrentHashMap<>();
    private final Map<String, Object> locks = new ConcurrentHashMap<>();

    @Override
    public <T> T execute(String scope, String key, Object requestPayload, Class<T> resultType, Supplier<T> action) {
        validateKey(key);
        String fullKey = currentUserPrefix() + "|" + scope + "|" + key;
        String requestHash = hash(requestPayload);
        Object lock = locks.computeIfAbsent(fullKey, k -> new Object());
        synchronized (lock) {
            cleanupExpired(fullKey);
            Entry existing = store.get(fullKey);
            if (existing != null) {
                if (!existing.requestHash().equals(requestHash)) {
                    throw new ScheduleException(ScheduleErrorCode.CONFLICT, "Idempotency-Key 相同但请求内容不同");
                }
                return deserialize(existing.resultJson(), resultType);
            }
            T result = action.get();
            store.put(fullKey, new Entry(requestHash, serialize(result), Instant.now().plus(TTL)));
            return result;
        }
    }

    private void validateKey(String key) {
        if (key == null || key.isBlank() || key.length() > 64) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "Idempotency-Key 长度须为 1～64");
        }
    }

    private String currentUserPrefix() {
        try {
            LoginUser user = SecurityUtils.currentUser();
            return String.valueOf(user.userId());
        } catch (RuntimeException e) {
            return "anonymous";
        }
    }

    private void cleanupExpired(String fullKey) {
        Entry entry = store.get(fullKey);
        if (entry != null && entry.expireAt().isBefore(Instant.now())) {
            store.remove(fullKey);
        }
    }

    private String hash(Object payload) {
        try {
            String json = payload == null ? "null" : objectMapper.writeValueAsString(payload);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(json.getBytes(StandardCharsets.UTF_8)));
        } catch (JsonProcessingException | NoSuchAlgorithmException ex) {
            throw new ScheduleException(ScheduleErrorCode.SERVICE_UNAVAILABLE, "幂等请求摘要计算失败");
        }
    }

    private String serialize(Object result) {
        if (result == null) {
            return NULL_SENTINEL;
        }
        try {
            return objectMapper.writeValueAsString(result);
        } catch (JsonProcessingException ex) {
            throw new ScheduleException(ScheduleErrorCode.SERVICE_UNAVAILABLE, "幂等结果序列化失败");
        }
    }

    private <T> T deserialize(String json, Class<T> resultType) {
        if (NULL_SENTINEL.equals(json) || resultType == null) {
            return null;
        }
        try {
            return objectMapper.readValue(json, resultType);
        } catch (JsonProcessingException ex) {
            throw new ScheduleException(ScheduleErrorCode.SERVICE_UNAVAILABLE, "幂等结果反序列化失败");
        }
    }

    private record Entry(String requestHash, String resultJson, Instant expireAt) {
    }
}
