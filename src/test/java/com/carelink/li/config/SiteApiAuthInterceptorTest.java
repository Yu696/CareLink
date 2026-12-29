package com.carelink.li.config;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.SiteAuthDtos;
import com.carelink.li.service.SiteAuthService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SiteApiAuthInterceptorTest {

    @Mock private SiteAuthService authService;

    private SiteApiAuthInterceptor interceptor;

    @BeforeEach
    void setUp() {
        SitePortConfiguration ports = new SitePortConfiguration(8081, 8082, authService);
        interceptor = new SiteApiAuthInterceptor(authService, ports);
    }

    @Test
    void pharmacyApiWithoutTokenIs401() {
        MockHttpServletRequest request = request("GET", "/api/li/v1/pharmacy-queue", 8081);
        assertBiz(() -> interceptor.preHandle(request, new MockHttpServletResponse(), new Object()),
                ErrorCode.UNAUTHORIZED);
    }

    @Test
    void pharmacyApiRejectsWrongRoleAndAcceptsLoggedInPharmacist() {
        SiteAuthDtos.AccountView admin = account("EXAM", "ADMIN");
        when(authService.session("PHARMACY", "admin-token")).thenReturn(admin);
        MockHttpServletRequest wrong = request("GET", "/api/li/v1/pharmacy-queue", 8081);
        wrong.addHeader("Authorization", "Bearer admin-token");
        assertBiz(() -> interceptor.preHandle(wrong, new MockHttpServletResponse(), new Object()),
                ErrorCode.FORBIDDEN);

        SiteAuthDtos.AccountView pharmacist = account("PHARMACY", "PHARMACIST");
        when(authService.session("PHARMACY", "pharm-token")).thenReturn(pharmacist);
        MockHttpServletRequest right = request("GET", "/api/li/v1/pharmacy-queue", 8081);
        right.addHeader("Authorization", "Bearer pharm-token");
        assertThat(interceptor.preHandle(right, new MockHttpServletResponse(), new Object())).isTrue();
        assertThat(SiteApiAuthInterceptor.ACCOUNT_ATTRIBUTE).isNotBlank();
        assertThat(right.getAttribute(SiteApiAuthInterceptor.ACCOUNT_ATTRIBUTE)).isSameAs(pharmacist);
    }

    @Test
    void cookieSessionIsAcceptedWhenBearerHeaderIsAbsent() {
        SiteAuthDtos.AccountView pharmacist = account("PHARMACY", "PHARMACIST");
        when(authService.session("PHARMACY", "cookie-token")).thenReturn(pharmacist);
        MockHttpServletRequest request = request("GET", "/api/li/v1/pharmacy-drugs", 8081);
        request.setCookies(new Cookie("carelink_pharmacy_session", "cookie-token"));

        assertThat(interceptor.preHandle(request, new MockHttpServletResponse(), new Object())).isTrue();
    }

    @Test
    void examStationRequiresExamDoctorAndAdminEquipmentRequiresAdmin() {
        SiteAuthDtos.AccountView doctor = account("EXAM", "EXAM_DOCTOR");
        when(authService.session("EXAM", "doctor-token")).thenReturn(doctor);
        MockHttpServletRequest exam = request("GET", "/api/li/v1/exam-station/equipment", 8082);
        exam.addHeader("Authorization", "Bearer doctor-token");
        assertThat(interceptor.preHandle(exam, new MockHttpServletResponse(), new Object())).isTrue();

        MockHttpServletRequest equipment = request("GET", "/api/li/v1/admin/medical-equipments", 8082);
        equipment.addHeader("Authorization", "Bearer doctor-token");
        assertBiz(() -> interceptor.preHandle(equipment, new MockHttpServletResponse(), new Object()),
                ErrorCode.FORBIDDEN);

        SiteAuthDtos.AccountView admin = account("EXAM", "ADMIN");
        when(authService.session("EXAM", "admin-token")).thenReturn(admin);
        MockHttpServletRequest adminEquipment = request("GET", "/api/li/v1/admin/medical-equipments/11", 8082);
        adminEquipment.addHeader("Authorization", "Bearer admin-token");
        assertThat(interceptor.preHandle(adminEquipment, new MockHttpServletResponse(), new Object())).isTrue();
    }

    @Test
    void publicAuthExchangeAndCrossGroupInternalApisAreNotBlockedByThisInterceptor() {
        SiteAuthDtos.AccountView pharmacist = account("PHARMACY", "PHARMACIST");
        when(authService.session("PHARMACY", "pharm-token")).thenReturn(pharmacist);
        MockHttpServletRequest exchange = request("POST", "/api/li/v1/site-auth/sso/exchange", 8081);
        assertThat(interceptor.preHandle(exchange, new MockHttpServletResponse(), new Object())).isTrue();
        MockHttpServletRequest config = request("GET", "/api/li/v1/site-auth/config", 8081);
        assertThat(interceptor.preHandle(config, new MockHttpServletResponse(), new Object())).isTrue();
        MockHttpServletRequest internal = request("GET", "/internal/li/v1/drugs", 8081);
        assertThat(interceptor.preHandle(internal, new MockHttpServletResponse(), new Object())).isTrue();
        MockHttpServletRequest health = request("GET", "/health", 8081);
        assertThat(interceptor.preHandle(health, new MockHttpServletResponse(), new Object())).isTrue();

        MockHttpServletRequest products = request("GET", "/api/li/v1/pharmacy-drugs", 8081);
        products.addHeader("Authorization", "Bearer pharm-token");
        assertThat(interceptor.preHandle(products, new MockHttpServletResponse(), new Object())).isTrue();
    }

    @Test
    void nonSitePortKeepsLegacyMockMvcContextUsable() {
        MockHttpServletRequest request = request("GET", "/api/li/v1/pharmacy-queue", 0);
        assertThat(interceptor.preHandle(request, new MockHttpServletResponse(), new Object())).isTrue();
    }

    private static SiteAuthDtos.AccountView account(String site, String role) {
        String doctor = "PHARMACIST".equals(role) ? "41" : "EXAM_DOCTOR".equals(role) ? "31" : null;
        return new SiteAuthDtos.AccountView("1", site, "user1", "测试人员", doctor, "20",
                List.of(role), true);
    }

    private static MockHttpServletRequest request(String method, String path, int port) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setLocalPort(port);
        return request;
    }

    private static void assertBiz(Runnable action, ErrorCode code) {
        assertThatThrownBy(action::run).isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).errorCode()).isEqualTo(code));
    }
}
