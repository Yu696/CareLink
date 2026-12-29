package com.carelink.li.client;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.config.CareLinkClientProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 余组统一身份/人员映射接口：
 * <ul>
 *   <li>AUTH-02  POST /api/v1/auth/login（用户名、密码由余组校验）</li>
 *   <li>AUTH-04  GET  /api/v1/auth/me（校验用户登录令牌并读取实时账号、角色）</li>
 *   <li>AUTH-03  POST /api/v1/auth/logout</li>
 *   <li>COM-09   GET  /internal/v1/doctors/by-user/{userId}（用户账号 → doctorId）</li>
 * </ul>
 * 李组不保存密码、不自行注册或校验账号。AUTH 接口用用户 Bearer 令牌，COM-09 用李组服务凭据。
 */
@Component
public class YuAuthClient {

    public record Login(String token, String userId, String username, String realName, List<String> roles) {
    }

    public record Account(String userId, String username, String realName, String status, List<String> roles) {
    }

    public record DoctorMapping(String doctorId, String status) {
    }

    private final RestClient http;
    private final ObjectMapper objectMapper;
    private final String serviceToken;
    private final boolean configured;

    public YuAuthClient(CareLinkClientProperties properties, ObjectMapper objectMapper) {
        CareLinkClientProperties.Yu yu = properties.getYu();
        this.configured = yu.configured();
        this.http = configured
                ? HttpJsonSupport.restClient(yu.getBaseUrl(), yu.getConnectTimeoutMs(), yu.getReadTimeoutMs())
                : null;
        this.objectMapper = objectMapper;
        this.serviceToken = yu.getServiceToken();
    }

    /** 用户名密码只发给余组 AUTH-02，李组不校验也不保存密码。 */
    public Login login(String username, String password) {
        requireConfigured();
        try {
            String body = http.post().uri("/api/v1/auth/login")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new LoginBody(username, password))
                    .retrieve().body(String.class);
            JsonNode data = HttpJsonSupport.requireSuccessData(
                    HttpJsonSupport.readTree(objectMapper, body));
            return new Login(data.path("token").asText(null), data.path("userId").asText(null),
                    data.path("username").asText(null), nullableText(data, "realName"), roles(data));
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            if (status == 401 || status == 403) {
                throw new BizException(ErrorCode.UNAUTHORIZED, "余组统一身份：账号或密码错误");
            }
            if (status == 400) {
                throw new BizException(ErrorCode.INVALID, "余组统一身份判定登录参数有误");
            }
            throw new BizException(ErrorCode.UNAVAILABLE, "余组统一身份暂不可用");
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组统一身份暂不可用");
        }
    }

    /** 校验余组用户令牌（Authorization: Bearer <token>）并读取实时账号状态与角色。 */
    public Account me(String authorization) {
        requireConfigured();
        if (authorization == null || !authorization.startsWith("Bearer ")
                || authorization.substring(7).isBlank()) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "请先登录余组统一账号");
        }
        try {
            String body = http.get().uri("/api/v1/auth/me")
                    .header("Authorization", authorization)
                    .retrieve().body(String.class);
            JsonNode data = HttpJsonSupport.requireSuccessData(
                    HttpJsonSupport.readTree(objectMapper, body));
            String status = data.path("status").asText("");
            if (!"ENABLED".equals(status)) {
                throw new BizException(ErrorCode.UNAUTHORIZED, "账号已停用，请重新登录");
            }
            return new Account(data.path("userId").asText(null), data.path("username").asText(null),
                    nullableText(data, "realName"), status, roles(data));
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            if (status == 401 || status == 403) {
                throw new BizException(ErrorCode.UNAUTHORIZED, "登录已失效，请重新登录");
            }
            throw new BizException(ErrorCode.UNAVAILABLE, "余组统一身份暂不可用");
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组统一身份暂不可用");
        }
    }

    /** COM-09。empty 表示余组明确返回该账号没有人员档案映射。 */
    public Optional<DoctorMapping> mapDoctor(String userId) {
        requireConfigured();
        if (userId == null || userId.isBlank()) return Optional.empty();
        try {
            String encoded = URLEncoder.encode(userId, StandardCharsets.UTF_8).replace("+", "%20");
            String body = http.get().uri("/internal/v1/doctors/by-user/" + encoded)
                    .header("X-Service-Token", serviceToken)
                    .retrieve().body(String.class);
            JsonNode data = HttpJsonSupport.requireSuccessData(
                    HttpJsonSupport.readTree(objectMapper, body));
            return Optional.of(new DoctorMapping(data.path("doctorId").asText(null),
                    data.path("status").asText(null)));
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            if (status == 404) return Optional.empty();
            if (status == 401 || status == 403) {
                throw new BizException(ErrorCode.FORBIDDEN, "余组拒绝李组人员映射查询");
            }
            throw new BizException(ErrorCode.UNAVAILABLE, "余组人员目录暂不可用");
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组人员目录暂不可用");
        }
    }

    /** AUTH-03：使当前余组用户令牌失效。 */
    public void logout(String authorization) {
        requireConfigured();
        if (authorization == null || !authorization.startsWith("Bearer ")) return;
        try {
            String body = http.post().uri("/api/v1/auth/logout")
                    .header("Authorization", authorization)
                    .retrieve().body(String.class);
            JsonNode root = HttpJsonSupport.readTree(objectMapper, body);
            if (root == null || root.path("code").asInt() != 200) {
                throw new BizException(ErrorCode.UNAVAILABLE, "余组统一身份退出失败");
            }
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            if (status == 401) return; // 令牌已失效等同于退出成功
            throw new BizException(ErrorCode.UNAVAILABLE, "余组统一身份退出失败");
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组统一身份退出失败");
        }
    }

    private void requireConfigured() {
        if (!configured) {
            throw new BizException(ErrorCode.UNAVAILABLE,
                    "余组统一身份未配置：请设置 CARELINK_YU_BASE_URL 与 CARELINK_YU_SERVICE_TOKEN");
        }
    }

    private static List<String> roles(JsonNode data) {
        List<String> roles = new ArrayList<String>();
        JsonNode rolesNode = data.path("roles");
        if (rolesNode.isArray()) {
            for (JsonNode role : rolesNode) {
                if (role.isTextual() && !role.asText().isBlank()) roles.add(role.asText());
            }
        }
        return roles;
    }

    private static String nullableText(JsonNode data, String field) {
        JsonNode value = data.path(field);
        return value.isMissingNode() || value.isNull() ? null : value.asText();
    }

    private record LoginBody(String username, String password) {
        @Override
        public String toString() {
            return "LoginBody[redacted]";
        }
    }
}
