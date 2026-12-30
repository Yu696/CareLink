package org.carelink.yu.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import org.carelink.common.*;
import org.carelink.yu.payment.PaymentIdempotencyStore;
import org.springframework.stereotype.Component;

/** One Yu instance. Cache successful committed responses only, serialize concurrent requests per key. */
@Component
@RequiredArgsConstructor
public class RequestReplay {
    private final ObjectMapper json;
    private final PaymentIdempotencyStore store;
    private final Object[] locks = IntStream.range(0,128).mapToObj(i -> new Object()).toArray();

    public <T> T once(String scope, String key, Object request, Class<T> type, Supplier<T> action) {
        if (key == null || key.isBlank() || key.length() > 64) throw new BusinessException(ErrorCode.INVALID);
        var id = scope + ":" + key;
        synchronized (locks[Math.floorMod(id.hashCode(),locks.length)]) {
            try {
                var hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(request)));
                String saved = store.get(id);
                if (saved != null) {
                    var node = json.readTree(saved);
                    if (!hash.equals(node.path("hash").asText())) throw new BusinessException(ErrorCode.COMMON_CONFLICT);
                    return json.treeToValue(node.get("value"), type);
                }
                T value = action.get();
                var node = json.createObjectNode().put("hash",hash);
                node.set("value",json.valueToTree(value));
                store.put(id,json.writeValueAsString(node),Duration.ofHours(24));
                return value;
            } catch (java.io.IOException | java.security.NoSuchAlgorithmException e) {
                throw new BusinessException(ErrorCode.INTERNAL);
            }
        }
    }
}
