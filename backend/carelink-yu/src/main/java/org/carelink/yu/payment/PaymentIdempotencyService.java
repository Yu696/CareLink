package org.carelink.yu.payment;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * PAY-C01 / PAY-C03 / PAY-C04 的 Idempotency-Key 重放：按调用身份、操作与键去重，
 * 24 小时内相同内容重放原结果，换内容返回 409。身份取当前受信服务（X-Service-Token）。
 */
@Service
@RequiredArgsConstructor
public class PaymentIdempotencyService {
    private static final Logger log = LoggerFactory.getLogger(PaymentIdempotencyService.class);
    private static final Duration TTL = Duration.ofHours(24);
    private static final String CALLER = "service";

    private final PaymentIdempotencyStore store;
    private final ObjectMapper json;

    public <T> T execute(String action, String idempotencyKey, Object request, Class<T> responseType,
                         Supplier<T> call) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 64)
            throw new BusinessException(ErrorCode.INVALID);
        String fingerprint = fingerprint(request);
        String storageKey = CALLER + ":" + action + ":" + idempotencyKey;
        String stored = store.get(storageKey);
        if (stored != null) {
            try {
                var node = json.readTree(stored);
                if (!fingerprint.equals(node.path("fingerprint").asText()))
                    throw new BusinessException(ErrorCode.PAY_IDEMPOTENCY_CONFLICT);
                return json.treeToValue(node.path("response"), responseType);
            } catch (JsonProcessingException e) {
                throw new BusinessException(ErrorCode.INTERNAL);
            }
        }
        T result = call.get();
        try {
            var node = json.createObjectNode();
            node.put("fingerprint", fingerprint);
            node.set("response", json.valueToTree(result));
            store.put(storageKey, json.writeValueAsString(node), TTL);
        } catch (JsonProcessingException e) {
            throw new BusinessException(ErrorCode.INTERNAL);
        } catch (RuntimeException e) {
            // 重放记录写入失败不影响已提交的业务结果；业务唯一键仍保证重试幂等。
            log.warn("Payment idempotency store write failed: {}", e.getClass().getSimpleName());
        }
        return result;
    }

    private String fingerprint(Object request) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(json.writeValueAsString(request).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (JsonProcessingException | NoSuchAlgorithmException e) {
            throw new BusinessException(ErrorCode.INVALID);
        }
    }
}
