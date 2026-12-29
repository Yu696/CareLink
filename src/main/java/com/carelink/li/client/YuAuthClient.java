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
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 余组统一身份内部接口（李组后端经 Tailscale 调用，全部携带 X-Service-Token）：
 * <ul>
 *   <li>POST /internal/v1/auth/exchange：一次性跳转码换工作台 token 与身份（user.target 为余组判定）</li>
 *   <li>GET  /internal/v1/auth/me：X-Workspace-Token 实时复核账号、角色与目标组</li>
 *   <li>POST /internal/v1/auth/logout：X-Workspace-Token 注销本次余组登录会话</li>
 *   <li>COM-09 GET /internal/v1/doctors/by-user/{userId}：账号 ID → doctorId</li>
 * </ul>
 * 工作台 token 与访问令牌只在李组后端保存和使用，不下发浏览器、不写入 URL。
 */
@Component
public class YuAuthClient {

    public static final String DEFAULT_LOGIN_URL = "http://101.132.170.185/login";

    public record Account(String userId, String username, String realName, List<String> roles,
                          String target, Instant expiresAt) {
    }

    public record Exchange(String token, Account user) {
        @Override
        public String toString() {
            return "Exchange[redacted]";
        }
    }

    public record DoctorMapping(String doctorId, String status) {
    }

    private final RestClient http;
    private final ObjectMapper objectMapper;
    private final String serviceToken;
    private final String loginUrl;
    private final boolean configured;

    public YuAuthClient(CareLinkClientProperties properties, ObjectMapper objectMapper) {
        CareLinkClientProperties.Yu yu = properties.getYu();
        this.configured = yu.configured();
        this.http = configured
                ? HttpJsonSupport.restClient(yu.getBaseUrl(), yu.getConnectTimeoutMs(), yu.getReadTimeoutMs())
                : null;
        this.objectMapper = objectMapper;
        this.serviceToken = yu.getServiceToken();
        String configuredLoginUrl = yu.getLoginUrl();
        this.loginUrl = configuredLoginUrl == null || configuredLoginUrl.isBlank()
                ? DEFAULT_LOGIN_URL : configuredLoginUrl.trim();
    }

    /** 余组统一登录页地址；李组登录失效或退出后回到这里重新获取跳转码。 */
    public String loginUrl() {
        return loginUrl;
    }

    /** 一次性跳转码换工作台 token 与身份。code 只放在 JSON 请求体，不放入查询串或日志。 */
    public Exchange exchange(String code) {
        requireConfigured();
        try {
            String body = http.post().uri("/internal/v1/auth/exchange")
                    .header("X-Service-Token", serviceToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new CodeBody(code))
                    .retrieve().body(String.class);
            JsonNode data = HttpJsonSupport.requireSuccessData(
                    HttpJsonSupport.readTree(objectMapper, body));
            String token = data.path("token").asText(null);
            JsonNode user = data.path("user");
            if (token == null || token.isBlank() || !user.isObject()) {
                throw new BizException(ErrorCode.UNAVAILABLE, "余组统一身份返回不完整");
            }
            return new Exchange(token, account(user));
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            if (status == 400) {
                throw new BizException(ErrorCode.INVALID, "统一登录跳转码格式不正确");
            }
            if (status == 401) {
                throw new BizException(ErrorCode.UNAUTHORIZED, "统一登录跳转码已失效或已使用，请重新登录");
            }
            if (status == 403) {
                throw new BizException(ErrorCode.FORBIDDEN, "统一登录未通过岗位或服务校验，请重新登录");
            }
            throw new BizException(ErrorCode.UNAVAILABLE, "余组统一身份暂不可用");
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组统一身份暂不可用");
        }
    }

    /** 用 X-Workspace-Token 原值实时复核，不接受或发送 Authorization。 */
    public Account me(String workspaceToken) {
        requireConfigured();
        if (workspaceToken == null || workspaceToken.isBlank()) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "请先登录医院统一身份");
        }
        try {
            String body = http.get().uri("/internal/v1/auth/me")
                    .header("X-Service-Token", serviceToken)
                    .header("X-Workspace-Token", workspaceToken)
                    .retrieve().body(String.class);
            JsonNode data = HttpJsonSupport.requireSuccessData(
                    HttpJsonSupport.readTree(objectMapper, body));
            return account(data);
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

    /** 注销本次余组登录会话（X-Workspace-Token 原值）。401 表示本来已失效，等同退出成功。 */
    public void logout(String workspaceToken) {
        requireConfigured();
        if (workspaceToken == null || workspaceToken.isBlank()) return;
        try {
            String body = http.post().uri("/internal/v1/auth/logout")
                    .header("X-Service-Token", serviceToken)
                    .header("X-Workspace-Token", workspaceToken)
                    .retrieve().body(String.class);
            JsonNode root = HttpJsonSupport.readTree(objectMapper, body);
            if (root == null || root.path("code").asInt() != 200) {
                throw new BizException(ErrorCode.UNAVAILABLE, "余组统一身份退出失败");
            }
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 401) return;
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

    private static Account account(JsonNode data) {
        String userId = data.path("userId").asText(null);
        if (userId == null || userId.isBlank()) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组统一身份返回不完整");
        }
        return new Account(userId, nullableText(data, "username"), nullableText(data, "realName"),
                roles(data), nullableText(data, "target"), instant(nullableText(data, "expiresAt")));
    }

    private static Instant instant(String text) {
        if (text == null || text.isBlank()) return null;
        try {
            return OffsetDateTime.parse(text).toInstant();
        } catch (DateTimeParseException e) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组统一身份返回的会话期限无法解析");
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

    private record CodeBody(String code) {
        @Override
        public String toString() {
            return "CodeBody[redacted]";
        }
    }
}
