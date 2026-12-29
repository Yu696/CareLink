package com.carelink.li.service;

import com.carelink.li.client.YuAuthClient;
import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.SiteAuthDtos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SiteAuthServiceTest {

    @Mock private YuAuthClient yuAuth;
    private SiteAuthService service;

    @BeforeEach
    void setUp() {
        service = new SiteAuthService(yuAuth);
    }

    @Test
    void loginUsesYuTokenAndMapsUserIdToDoctorIdThroughCom09() {
        when(yuAuth.login("pharm01", "abc12345")).thenReturn(new YuAuthClient.Login(
                "yu-token", "1006", "pharm01", "罗星辰", List.of("PHARMACIST")));
        when(yuAuth.mapDoctor("1006")).thenReturn(Optional.of(
                new YuAuthClient.DoctorMapping("3004", "ACTIVE")));

        SiteAuthDtos.LoginResult result = service.login("PHARMACY",
                new SiteAuthDtos.LoginRequest(" pharm01 ", "abc12345"));

        assertThat(result.token()).isEqualTo("yu-token");
        assertThat(result.account().accountId()).isEqualTo("1006");
        assertThat(result.account().doctorId()).isEqualTo("3004");
        assertThat(result.account().displayName()).isEqualTo("罗星辰");
        assertThat(result.account().roles()).containsExactly("PHARMACIST");
        verify(yuAuth).login("pharm01", "abc12345");
        verify(yuAuth).mapDoctor("1006");
    }

    @Test
    void patientOrWrongRoleCannotLoginToWorkstation() {
        when(yuAuth.login("patient", "pw")).thenReturn(new YuAuthClient.Login(
                "tok", "1002", "patient", "患者", List.of("PATIENT")));
        assertBiz(() -> service.login("EXAM", new SiteAuthDtos.LoginRequest("patient", "pw")),
                ErrorCode.FORBIDDEN);
        verify(yuAuth, never()).mapDoctor(anyString());
    }

    @Test
    void accountWithoutDoctorMappingCannotEnterClinicalWorkstation() {
        when(yuAuth.login("exam01", "pw")).thenReturn(new YuAuthClient.Login(
                "tok", "1005", "exam01", "吴清扬", List.of("EXAM_DOCTOR")));
        when(yuAuth.mapDoctor("1005")).thenReturn(Optional.empty());

        assertBiz(() -> service.login("EXAM", new SiteAuthDtos.LoginRequest("exam01", "pw")),
                ErrorCode.FORBIDDEN);
    }

    @Test
    void adminUsesYuAdminRoleWithoutDoctorMapping() {
        when(yuAuth.login("admin", "pw")).thenReturn(new YuAuthClient.Login(
                "admin-token", "1001", "admin", "管理员", List.of("ADMIN")));

        SiteAuthDtos.LoginResult result = service.login("EXAM",
                new SiteAuthDtos.LoginRequest("admin", "pw"));

        assertThat(result.account().roles()).containsExactly("ADMIN");
        assertThat(result.account().doctorId()).isNull();
        verify(yuAuth).login("admin", "pw");
        verify(yuAuth, never()).mapDoctor(anyString());
    }

    @Test
    void sessionValidatesYuTokenEachTimeAndMapsDoctor() {
        when(yuAuth.me("Bearer exam-token")).thenReturn(new YuAuthClient.Account(
                "1005", "demo_exam", "吴清扬", "ENABLED", List.of("EXAM_DOCTOR")));
        when(yuAuth.mapDoctor("1005")).thenReturn(Optional.of(
                new YuAuthClient.DoctorMapping("3003", "ACTIVE")));

        SiteAuthDtos.AccountView account = service.session("EXAM", "exam-token");

        assertThat(account).isNotNull();
        assertThat(account.doctorId()).isEqualTo("3003");
        assertThat(account.roles()).containsExactly("EXAM_DOCTOR");
    }

    @Test
    void invalidOrCrossSiteSessionReturnsNull() {
        when(yuAuth.me("Bearer bad")).thenThrow(new BizException(ErrorCode.UNAUTHORIZED));
        assertThat(service.session("PHARMACY", "bad")).isNull();

        when(yuAuth.me("Bearer pharmacy-token")).thenReturn(new YuAuthClient.Account(
                "1006", "demo_pharmacy", "罗星辰", "ENABLED", List.of("PHARMACIST")));
        assertThat(service.session("EXAM", "pharmacy-token")).isNull();
        verify(yuAuth, never()).mapDoctor(anyString());
    }

    @Test
    void logoutUsesYuAuth03() {
        service.logout("PHARMACY", "token-1");
        verify(yuAuth).logout("Bearer token-1");
    }

    @Test
    void submittedDoctorIdMustMatchMappedDoctorId() {
        SiteAuthDtos.AccountView actor = new SiteAuthDtos.AccountView(
                "1006", "PHARMACY", "pharm01", "罗星辰", "3004", null, List.of("PHARMACIST"), true);
        SiteAuthService.requireSubmittedDoctor(actor, " 3004 ");
        assertBiz(() -> SiteAuthService.requireSubmittedDoctor(actor, "41"), ErrorCode.FORBIDDEN);
        SiteAuthDtos.AccountView admin = new SiteAuthDtos.AccountView(
                "1001", "EXAM", "admin", "管理员", null, null, List.of("ADMIN"), true);
        assertBiz(() -> SiteAuthService.requireSubmittedDoctor(admin, "41"), ErrorCode.FORBIDDEN);
    }

    private static void assertBiz(Runnable action, ErrorCode code) {
        assertThatThrownBy(action::run).isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).errorCode()).isEqualTo(code));
    }
}
