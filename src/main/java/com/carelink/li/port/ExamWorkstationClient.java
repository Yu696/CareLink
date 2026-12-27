package com.carelink.li.port;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.mapper.ExamLineMapper.Staff;
import com.carelink.li.service.SiteAuthService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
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
    private final String yuAuth;
    private final String shenAuth;
    private final boolean preview;
    private final SiteAuthService siteAuth;

    public ExamWorkstationClient(@Value("${CARELINK_EXAM_YU_URL:}") String yu,
                                 @Value("${CARELINK_EXAM_SHEN_URL:}") String shen,
                                 @Value("${CARELINK_EXAM_YU_TOKEN:}") String yuToken,
                                 @Value("${CARELINK_EXAM_SHEN_TOKEN:}") String shenToken,
                                 @Value("${CARELINK_EXAM_QUEUE_PREVIEW:false}") boolean preview,
                                 SiteAuthService siteAuth) {
        this.yu = yu;
        this.shen = shen;
        this.yuAuth = yuToken;
        this.shenAuth = "Bearer " + shenToken;
        this.preview = preview;
        this.siteAuth = siteAuth;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1500);
        factory.setReadTimeout(3000);
        this.http = RestClient.builder().requestFactory(factory).requestInterceptor(new ExamHttpTrace()).build();
    }

    // 工作站入队、分诊的操作角色和响应格式待组内确认，未开启联调时禁止发送试拟载荷。
    public long operator(String auth) {
        if (auth == null || !auth.startsWith("Bearer ") || auth.substring(7).isBlank()) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        var localAccount = siteAuth.examAccountFromAuthorization(auth);
        if (localAccount != null) {
            if (localAccount.roles() == null || !localAccount.roles().contains(SiteAuthService.ROLE_EXAM_DOCTOR)
                    || localAccount.doctorId() == null) {
                throw new BizException(ErrorCode.FORBIDDEN, "当前账号没有检查检验医生岗位权限");
            }
            return Long.parseLong(localAccount.doctorId());
        }
        if (!preview || yu.isBlank() || shen.isBlank() || yuAuth.isBlank() || shenAuth.isBlank()
                || shenAuth.substring(7).isBlank()) {
            throw new BizException(ErrorCode.UNAVAILABLE, "检查工作站联调配置尚未启用");
        }
        var account = get(yu + "/api/v1/auth/me", auth);
        boolean exam = false;
        for (var role : account.path("roles")) exam |= "EXAM_DOCTOR".equals(role.textValue());
        if (!exam) throw new BizException(ErrorCode.FORBIDDEN);
        var mapped = getInternal(yu + "/internal/v1/doctors/by-user/" + identifier(account, "userId"), yuAuth);
        if (!"ACTIVE".equals(mapped.path("status").textValue())) throw new BizException(ErrorCode.FORBIDDEN);
        return identifier(mapped, "doctorId");
    }

    public long equipmentAdmin(String auth) {
        if (auth == null || !auth.startsWith("Bearer ") || auth.substring(7).isBlank())
            throw new BizException(ErrorCode.UNAUTHORIZED);
        var localAccount = siteAuth.examAccountFromAuthorization(auth);
        if (localAccount != null) {
            if (localAccount.roles() == null || !localAccount.roles().contains(SiteAuthService.ROLE_ADMIN)) {
                throw new BizException(ErrorCode.FORBIDDEN, "仅管理员可以维护仪器档案");
            }
            return Long.parseLong(localAccount.accountId());
        }
        if (!preview || yu.isBlank()) throw unavailable();
        var account = get(yu + "/api/v1/auth/me", auth);
        if ("ENABLED".equals(account.path("status").textValue()) && account.path("roles").isArray()) {
            for (var role : account.path("roles")) {
                if ("ADMIN".equals(role.textValue())) return identifier(account, "userId");
            }
        }
        throw new BizException(ErrorCode.FORBIDDEN);
    }

    public void requireDepartment(String auth, long department) {
        var localAccount = siteAuth.examAccountFromAuthorization(auth);
        if (localAccount != null) {
            // 管理员不绑定医生档案，可维护任意合法科室的仪器；临床账号仍只能操作本科室。
            if (localAccount.roles() != null && localAccount.roles().contains(SiteAuthService.ROLE_ADMIN)) {
                return;
            }
            if (!Long.toString(department).equals(localAccount.departmentId())) {
                throw new BizException(ErrorCode.UNPROCESSABLE, "科室已停用或不匹配");
            }
            return;
        }
        var dept = get(yu + "/api/v1/departments/" + department, auth);
        if (identifier(dept, "departmentId") != department || !"ENABLED".equals(dept.path("status").textValue()))
            throw new BizException(ErrorCode.UNPROCESSABLE, "科室已停用或不匹配");
    }

    public void qualify(Staff staff) {
        if (yuAuth.isBlank()) throw unavailable();
        var doctor = getInternal(yu + "/internal/v1/doctors/" + staff.doctorId()
                + "?departmentId=" + staff.departmentId() + "&roleCode=EXAM_DOCTOR", yuAuth);
        if (!qualified(doctor, staff)) throw new BizException(ErrorCode.FORBIDDEN);
    }

    /** 是否为检查检验本站登录的工作站账号会话（不是余组医生访问令牌）。 */
    public boolean usesLocalExamSession(String auth) {
        return siteAuth.examAccountFromAuthorization(auth) != null;
    }

    public Set<Long> eligible(Set<Long> doctors, long department) {
        var ids = doctors.stream().map(String::valueOf).toList();
        var result = new HashSet<Long>();
        for (int page = 1; page <= (ids.size() + 99) / 100; page++) {
            var data = post(yu + "/internal/v1/doctors/search", yuAuth, null,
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
        var data = get(shen + "/internal/shen/v1/exam-requests/" + request + "/check-in", shenAuth);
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
}
