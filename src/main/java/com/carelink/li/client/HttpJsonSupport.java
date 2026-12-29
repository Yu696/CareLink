package com.carelink.li.client;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.time.Duration;

/**
 * 跨组 HTTP 调用共用：超时、统一响应外壳解析。不记录 token 或响应原文中的敏感字段。
 */
public final class HttpJsonSupport {

    private HttpJsonSupport() {
    }

    public static RestClient restClient(String baseUrl, int connectTimeoutMs, int readTimeoutMs) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        return RestClient.builder()
                .baseUrl(trimTrailingSlash(baseUrl))
                .requestFactory(factory)
                .build();
    }

    public static JsonNode readTree(ObjectMapper objectMapper, String body) {
        if (body == null || body.isBlank()) {
            throw new BizException(ErrorCode.UNAVAILABLE, "外部服务返回空响应");
        }
        try {
            return objectMapper.readTree(body);
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAVAILABLE, "外部服务返回无法解析");
        }
    }

    public static JsonNode requireSuccessData(JsonNode root) {
        if (root == null || !root.has("code") || root.get("code").asInt() != 200) {
            throw new BizException(ErrorCode.UNAVAILABLE, "外部服务返回失败");
        }
        JsonNode data = root.get("data");
        if (data == null || data.isNull()) {
            throw new BizException(ErrorCode.UNAVAILABLE, "外部服务成功响应缺少 data");
        }
        return data;
    }

    public static BizException mapHttpFailure(RestClientResponseException e, String dependency) {
        int status = e.getStatusCode().value();
        if (status == 401) {
            return new BizException(ErrorCode.UNAUTHORIZED, dependency + " 要求重新认证");
        }
        if (status == 403) {
            return new BizException(ErrorCode.FORBIDDEN, dependency + " 拒绝访问");
        }
        if (status == 404) {
            return new BizException(ErrorCode.NOT_FOUND, dependency + " 未找到对应记录");
        }
        if (status == 409) {
            return new BizException(ErrorCode.CONFLICT, dependency + " 幂等键或业务状态冲突");
        }
        if (status == 400) {
            return new BizException(ErrorCode.INVALID, dependency + " 判定请求参数有误");
        }
        if (status == 422) {
            return new BizException(ErrorCode.UNPROCESSABLE, dependency + " 输出不符合约定");
        }
        return new BizException(ErrorCode.UNAVAILABLE, dependency + " 暂不可用");
    }

    public static MediaType json() {
        return MediaType.APPLICATION_JSON;
    }

    private static String trimTrailingSlash(String baseUrl) {
        if (baseUrl.endsWith("/")) {
            return baseUrl.substring(0, baseUrl.length() - 1);
        }
        return baseUrl;
    }
}
