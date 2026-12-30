package org.carelink.yu.auth;

import static java.nio.charset.StandardCharsets.UTF_8;
import java.security.MessageDigest;
import java.util.EnumMap;
import java.util.Collections;
import jakarta.servlet.http.HttpServletRequest;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class ServiceCredentials {
    private final EnumMap<ServiceIdentity, byte[]> keys = new EnumMap<>(ServiceIdentity.class);

    public ServiceCredentials(@Value("${carelink.services.shen:}") String shen,
                              @Value("${carelink.services.li:}") String li) {
        if (!shen.isBlank() && shen.equals(li)) throw new IllegalArgumentException("服务密钥不能相同");
        add(ServiceIdentity.SHEN, shen);
        add(ServiceIdentity.LI, li);
    }

    private void add(ServiceIdentity id, String value) {
        if (value.isBlank()) return;
        if (value.length() < 32) throw new IllegalArgumentException("服务密钥至少 32 位");
        keys.put(id, value.getBytes(UTF_8));
    }

    public ServiceIdentity authenticate(HttpServletRequest request) {
        var supplied = Collections.list(request.getHeaders("X-Service-Token"));
        if (supplied.size() == 1) {
            var bytes = supplied.getFirst().getBytes(UTF_8);
            for (var entry : keys.entrySet())
                if (MessageDigest.isEqual(entry.getValue(), bytes)) return entry.getKey();
        }
        throw new BusinessException(ErrorCode.FORBIDDEN);
    }
}
