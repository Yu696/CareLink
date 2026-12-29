package com.carelink.li.port;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.config.CareLinkClientProperties;
import com.carelink.li.dto.SiteAuthDtos;
import com.carelink.li.mapper.ExamLineMapper.Staff;
import com.carelink.li.service.SiteAuthService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.*;

@Component
public class ExamWorkstationClient {
    private final RestClient http;
    private final String yu;
    private final String shen;
    private final String yuServiceToken;
    private final String shenServiceToken;
    private final boolean yuConfigured;
    private final boolean shenConfigured;
    private final SiteAuthService siteAuth;

    public ExamWorkstationClient(CareLinkClientProperties properties, SiteAuthService siteAuth) {
        this.yu = properties.getYu().getBaseUrl();
        this.shen = properties.getShen().getBaseUrl();
        this.yuServiceToken = properties.getYu().getServiceToken();
        this.shenServiceToken = properties.getShen().getServiceToken();
        this.yuConfigured = properties.getYu().configured();
        this.shenConfigured = properties.getShen().configured();
        this.siteAuth = siteAuth;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1500);
        factory.setReadTimeout(3000);
        this.http = RestClient.builder().requestFactory(factory).requestInterceptor(new ExamHttpTrace()).build();
    }

    /**
     * 检查医生身份：按李组会话 ID 解析余组工作台 token 并实时复核，要求 EXAM_DOCTOR 角色；
     * COM-09 已由会话服务用 userId 换得 doctorId。
     */
    public long operator(String auth) {
        SiteAuthDtos.AccountView account = session(auth);
        if (account.roles() == null || !account.roles().contains("EXAM_DOCTOR")) {
            throw new BizException(ErrorCode.FORBIDDEN, "当前账号没有检查检验医生岗位权限");
        }
        return parseId(account.doctorId());
    }

    public long equipmentAdmin(String auth) {
        SiteAuthDtos.AccountView account = session(auth);
        if (account.roles() != null && account.roles().contains("ADMIN")) {
            return parseId(account.accountId());
        }
        throw new BizException(ErrorCode.FORBIDDEN, "仅管理员可以维护仪器档案");
    }

    /** 科室启用状态走余组内部科室接口（服务身份），不转发浏览器令牌。 */
    public void requireDepartment(long department) {
        if (!yuConfigured) throw unavailable();
        var dept = getInternal(yu + "/internal/v1/departments/" + department, yuServiceToken);
        if (identifier(dept, "departmentId") != department || !"ENABLED".equals(dept.path("status").textValue()))
            throw new BizException(ErrorCode.UNPROCESSABLE, "科室已停用或不匹配");
    }

    public void qualify(Staff staff) {
        if (!yuConfigured) throw unavailable();
        var doctor = getInternal(yu + "/internal/v1/doctors/" + staff.doctorId()
                + "?departmentId=" + staff.departmentId() + "&roleCode=EXAM_DOCTOR", yuServiceToken);
        if (!qualified(doctor, staff)) throw new BizException(ErrorCode.FORBIDDEN);
    }

    public Set<Long> eligible(Set<Long> doctors, long department) {
        var ids = doctors.stream().map(String::valueOf).toList();
        var result = new HashSet<Long>();
        for (int page = 1; page <= (ids.size() + 99) / 100; page++) {
            var data = post(yu + "/internal/v1/doctors/search", yuServiceToken, null,
                    Map.of("doctorIds", ids, "departmentIds", List.of(Long.toString(department)),
                            "roleCode", "EXAM_DOCTOR", "enabled", true, "page", page, "size", 100));
            if (!data.path("items").isArray()) throw unavailable();
            for (var doctor : data.path("items")) {
                long id = identifier(doctor, "doctorId");
                if (doctors.contains(id) && qualified(doctor, new Staff(id, department))) result.add(id);
            }
            if (data.path("items").size() < 100) break;
        }
        return result;
    }

    private boolean qualified(JsonNode doctor, Staff staff) {
        if (identifier(doctor, "doctorId") != staff.doctorId()
                || !"ACTIVE".equals(doctor.path("status").textValue())) return false;
        for (var dept : doctor.path("departments")) {
            if (String.valueOf(staff.departmentId()).equals(dept.path("departmentId").textValue())) return true;
        }
        return false;
    }

    public Instant checkIn(long request, long registration) {
        return signedAt(request, registration).orElseThrow(() ->
                new BizException(ErrorCode.CONFLICT, "分项尚未签到"));
    }

    /** 只有沈组明确返回未签到才显示未签到，网络错误、归属不符等不能视为未签到。 */
    public Optional<Instant> signedAt(long request, long registration) {
        if (!shenConfigured) throw unavailable();
        var data = getInternal(shen + "/internal/shen/v1/exam-requests/" + request + "/check-in",
                shenServiceToken);
        if (identifier(data, "examRequestId") != request || identifier(data, "registrationId") != registration
                || !"PAID".equals(data.path("payStatus").textValue())) {
            throw new BizException(ErrorCode.CONFLICT, "分项或缴费信息不匹配");
        }
        if ("NOT_CHECKED_IN".equals(data.path("checkInStatus").textValue())
                && "PAID".equals(data.path("examState").textValue())) return Optional.empty();
        if (!"CHECKED_IN".equals(data.path("checkInStatus").textValue())
                || !"CHECKED_IN".equals(data.path("examState").textValue())) {
            throw new BizException(ErrorCode.CONFLICT, "分项未签到、未支付或状态不允许排队");
        }
        try {
            return Optional.of(OffsetDateTime.parse(data.path("checkedInAt").asText("")).toInstant());
        } catch (DateTimeParseException e) {
            throw unavailable();
        }
    }

    private JsonNode getInternal(String url, String token) {
        return exchange(http.get().uri(url).header("X-Service-Token", token));
    }

    private JsonNode post(String url, String auth, String key, Object body) {
        var req = http.post().uri(url).header("X-Service-Token", auth);
        if (key != null) req.header("Idempotency-Key", key);
        return exchange(req.body(body));
    }

    private JsonNode exchange(RestClient.RequestHeadersSpec<?> req) {
        try {
            var response = req.retrieve().body(JsonNode.class);
            if (response != null && response.path("code").asInt() == 200) return response.path("data");
        } catch (RestClientResponseException e) {
            switch (e.getStatusCode().value()) {
                case 401 -> throw new BizException(ErrorCode.UNAUTHORIZED);
                case 403, 404 -> throw new BizException(ErrorCode.FORBIDDEN);
                case 409 -> throw new BizException(ErrorCode.CONFLICT);
                default -> throw unavailable();
            }
        } catch (org.springframework.web.client.RestClientException e) {
            throw unavailable();
        }
        throw unavailable();
    }

    private long identifier(JsonNode node, String field) {
        var text = node.path(field).textValue();
        if (text != null && text.matches("[1-9][0-9]{0,18}")) {
            try {
                return Long.parseLong(text);
            } catch (NumberFormatException ignored) {
                // 不接受外端越界 ID
            }
        }
        throw unavailable();
    }

    private BizException unavailable() {
        return new BizException(ErrorCode.UNAVAILABLE, "工作站依赖不可用或响应格式错误");
    }

    private SiteAuthDtos.AccountView session(String auth) {
        if (auth == null || !auth.startsWith("Bearer ") || auth.substring(7).isBlank()) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        SiteAuthDtos.AccountView account = siteAuth.session(SiteAuthService.EXAM, auth.substring(7).trim());
        if (account == null) throw new BizException(ErrorCode.UNAUTHORIZED);
        return account;
    }

    private long parseId(String text) {
        if (text == null || !text.matches("[1-9][0-9]{0,18}")) throw unavailable();
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException ignored) {
            throw unavailable();
        }
    }
}
