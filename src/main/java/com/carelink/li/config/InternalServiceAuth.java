package com.carelink.li.config;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 李组对内接口 /internal/li/v1/** 的服务身份校验。
 * <p>按三组第二阶段约定，调用方使用 {@code X-Service-Token: <李组分配的服务凭据>}，原值传递、不加 Bearer 前缀。
 * 沈组出站的 {@code CARELINK_LI_SERVICE_TOKEN} 与本组入站的 {@code CARELINK_LI_INBOUND_SERVICE_TOKEN}
 * 必须是同一个值。未配置入站凭据时拒绝所有内部请求，不能把内部接口当成匿名可访问。</p>
 */
@Component
public class InternalServiceAuth {

    public static final String HEADER = "X-Service-Token";

    private final byte[] expected;

    public InternalServiceAuth(@Value("${CARELINK_LI_INBOUND_SERVICE_TOKEN:}") String token) {
        this.expected = token == null ? new byte[0] : token.trim().getBytes(StandardCharsets.UTF_8);
    }

    public void require(HttpServletRequest request) {
        require(request == null ? null : request.getHeader(HEADER));
    }

    /**
     * 校验 X-Service-Token 原值。空白凭据返回 503（配置缺失），缺失或不匹配返回 401，均使用常量时间比较。
     */
    public void require(String serviceToken) {
        if (expected.length == 0) {
            throw new BizException(ErrorCode.UNAVAILABLE, "李组入站服务凭据未配置");
        }
        if (serviceToken == null || serviceToken.isBlank()) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "服务身份验证失败");
        }
        byte[] actual = serviceToken.getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expected, actual)) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "服务身份验证失败");
        }
    }
}
