package com.carelink.li.port;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.client.YuAuthClient;
import com.carelink.li.config.CareLinkClientProperties;
import com.carelink.li.mapper.ExamLineMapper.Staff;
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
    private final YuAuthClient yuAuth;

    public ExamWorkstationClient(CareLinkClientProperties properties, YuAuthClient yuAuth) {
        this.yu = properties.getYu().getBaseUrl();
        this.shen = properties.getShen().getBaseUrl();
        this.yuServiceToken = properties.getYu().getServiceToken();
        this.shenServiceToken = properties.getShen().getServiceToken();
        this.yuConfigured = properties.getYu().configured();
        this.shenConfigured = properties.getShen().configured();
        this.yuAuth = yuAuth;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1500);
        factory.setReadTimeout(3000);
        this.http = RestClient.builder().requestFactory(factory).requestInterceptor(new ExamHttpTrace()).build();
    }

    /**
     * 检查医生身份：余组 AUTH-04 校验用户令牌 + EXAM_DOCTOR 角色，COM-09 用 userId 换 doctorId。
     */
    public long operator(String auth) {
        if (auth == null || !auth.startsWith("Bearer ") || auth.substring(7).isBlank()) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        YuAuthClient.Account account = yuAuth.me(auth);
        if (account.roles() == null || !account.roles().contains("EXAM_DOCTOR")) {
            throw new BizException(ErrorCode.FORBIDDEN, "当前账号没有检查检验医生岗位权限");
        }
        return mappedDoctorId(account);
    }

    public long equipmentAdmin(String auth) {
        if (auth == null || !auth.startsWith("Bearer ") || auth.substring(7).isBlank())
            throw new BizException(ErrorCode.UNAUTHORIZED);
        YuAuthClient.Account account = yuAuth.me(auth);
        if (account.roles() != null && account.roles().contains("ADMIN")) {
            return parseId(account.userId());
        }
        throw new BizException(ErrorCode.FORBIDDEN, "仅管理员可以维护仪器档案");
    }

    public void requireDepartment(String auth, long department) {
        if (!yuConfigured) throw unavailable();
        var dept = get(yu + "/api/v1/departments/" + department, auth);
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
        if (!shenConfigured) throw unavailable();
        var data = getInternal(shen + "/internal/shen/v1/exam-requests/" + request + "/check-in",
                shenServiceToken);
        if (identifier(data, "examRequestId") != request || identifier(data, "registrationId") != registration
                || !"CHECKED_IN".equals(data.path("checkInStatus").textValue())
                || !"CHECKED_IN".equals(data.path("examState").textValue())
                || !"PAID".equals(data.path("payStatus").textValue())) {
            throw new BizException(ErrorCode.CONFLICT, "分项未签到、未支付或状态不允许排队");
        }
        try {
            return OffsetDateTime.parse(data.path("checkedInAt").asText("")).toInstant();
        } catch (DateTimeParseException e) {
            throw unavailable();
        }
    }

    private JsonNode getInternal(String url, String token) {
        return exchange(http.get().uri(url).header("X-Service-Token", token));
    }

    private JsonNode get(String url, String auth) {
        return exchange(http.get().uri(url).header("Authorization", auth));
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

    private long mappedDoctorId(YuAuthClient.Account account) {
        YuAuthClient.DoctorMapping mapping = yuAuth.mapDoctor(account.userId())
                .orElseThrow(() -> new BizException(ErrorCode.FORBIDDEN, "余组账号没有对应的人员档案"));
        if (!"ACTIVE".equals(mapping.status())) {
            throw new BizException(ErrorCode.FORBIDDEN, "余组人员档案不是有效在职状态");
        }
        return parseId(mapping.doctorId());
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
