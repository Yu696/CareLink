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

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SiteAuthServiceTest {

    private static final String CODE = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";

    @Mock private YuAuthClient yuAuth;
    private SiteSessionStore sessions;
    private SiteAuthService service;
    private final Instant expiry = Instant.now().plusSeconds(3600);

    @BeforeEach
    void setUp() {
        sessions = new SiteSessionStore();
        service = new SiteAuthService(yuAuth, sessions);
    }

    @Test
    void exchangeCreatesLocalSessionAndMapsDoctorThroughCom09() {
        YuAuthClient.Account account = new YuAuthClient.Account(
                "1006", "pharm01", "罗星辰", List.of("PHARMACIST"), "pharmacy", expiry);
        when(yuAuth.exchange(CODE)).thenReturn(new YuAuthClient.Exchange("workspace-token", account));
        when(yuAuth.me("workspace-token")).thenReturn(account);
        when(yuAuth.mapDoctor("1006")).thenReturn(Optional.of(
                new YuAuthClient.DoctorMapping("3004", "ACTIVE")));

        SiteAuthService.IssuedSession issued = service.exchange("PHARMACY",
                new SiteAuthDtos.ExchangeRequest(CODE));

        assertThat(issued.sessionId()).hasSize(43).isNotEqualTo("workspace-token");
        assertThat(issued.expiresAt()).isEqualTo(expiry);
        assertThat(issued.account().accountId()).isEqualTo("1006");
        assertThat(issued.account().site()).isEqualTo("PHARMACY");
        assertThat(issued.account().doctorId()).isEqualTo("3004");
        assertThat(issued.account().displayName()).isEqualTo("罗星辰");
        assertThat(issued.account().roles()).containsExactly("PHARMACIST");
        SiteSessionStore.Session stored = sessions.get(issued.sessionId());
        assertThat(stored).isNotNull();
        assertThat(stored.workspaceToken()).isEqualTo("workspace-token");
        assertThat(stored.site()).isEqualTo("PHARMACY");
        assertThat(stored.expiresAt()).isEqualTo(expiry);
        verify(yuAuth).exchange(CODE);
        verify(yuAuth).me("workspace-token");
        verify(yuAuth).mapDoctor("1006");
    }

    @Test
    void exchangeRejectsMalformedCodeBeforeCallingYu() {
        assertBiz(() -> service.exchange("EXAM", new SiteAuthDtos.ExchangeRequest("short")),
                ErrorCode.INVALID);
        assertBiz(() -> service.exchange("PHARMACY", null), ErrorCode.INVALID);
        assertBiz(() -> service.exchange("UNKNOWN", new SiteAuthDtos.ExchangeRequest(CODE)), ErrorCode.INVALID);
        verifyNoInteractions(yuAuth);
    }

    @Test
    void exchangeRejectsCodeIssuedForAnotherWorkstationTarget() {
        YuAuthClient.Account exam = new YuAuthClient.Account(
                "1005", "demo_exam", "吴清扬", List.of("EXAM_DOCTOR"), "exam", expiry);
        when(yuAuth.exchange(CODE)).thenReturn(new YuAuthClient.Exchange("exam-workspace", exam));

        assertBiz(() -> service.exchange("PHARMACY", new SiteAuthDtos.ExchangeRequest(CODE)),
                ErrorCode.FORBIDDEN);
        verify(yuAuth, never()).me(anyString());
        verify(yuAuth, never()).mapDoctor(anyString());
        assertThat(sessions.size()).isZero();
    }

    @Test
    void exchangeUsesLiveRolesAndRejectsRevokedPosition() {
        YuAuthClient.Account exchanged = new YuAuthClient.Account(
                "1006", "pharm01", "罗星辰", List.of("PHARMACIST"), "pharmacy", expiry);
        YuAuthClient.Account live = new YuAuthClient.Account(
                "1006", "pharm01", "罗星辰", List.of("ADMIN"), "pharmacy", expiry);
        when(yuAuth.exchange(CODE)).thenReturn(new YuAuthClient.Exchange("workspace-token", exchanged));
        when(yuAuth.me("workspace-token")).thenReturn(live);

        assertBiz(() -> service.exchange("PHARMACY", new SiteAuthDtos.ExchangeRequest(CODE)),
                ErrorCode.FORBIDDEN);
        verify(yuAuth, never()).mapDoctor(anyString());
        assertThat(sessions.size()).isZero();
    }

    @Test
    void exchangeRejectsWhenLiveTargetChanged() {
        YuAuthClient.Account exchanged = new YuAuthClient.Account(
                "1005", "demo_exam", "吴清扬", List.of("EXAM_DOCTOR"), "exam", expiry);
        YuAuthClient.Account live = new YuAuthClient.Account(
                "1005", "demo_exam", "吴清扬", List.of("EXAM_DOCTOR"), "pharmacy", expiry);
        when(yuAuth.exchange(CODE)).thenReturn(new YuAuthClient.Exchange("workspace-token", exchanged));
        when(yuAuth.me("workspace-token")).thenReturn(live);

        assertBiz(() -> service.exchange("EXAM", new SiteAuthDtos.ExchangeRequest(CODE)),
                ErrorCode.FORBIDDEN);
        assertThat(sessions.size()).isZero();
    }

    @Test
    void accountWithoutActiveDoctorMappingCannotEnterClinicalWorkstation() {
        YuAuthClient.Account exchanged = new YuAuthClient.Account(
                "1005", "exam01", "吴清扬", List.of("EXAM_DOCTOR"), "exam", expiry);
        when(yuAuth.exchange(CODE)).thenReturn(new YuAuthClient.Exchange("workspace-token", exchanged));
        when(yuAuth.me("workspace-token")).thenReturn(exchanged);
        when(yuAuth.mapDoctor("1005")).thenReturn(Optional.empty());

        assertBiz(() -> service.exchange("EXAM", new SiteAuthDtos.ExchangeRequest(CODE)),
                ErrorCode.FORBIDDEN);
        assertThat(sessions.size()).isZero();
    }

    @Test
    void sessionResolvesLocalIdToWorkspaceTokenAndRevalidatesThroughMe() {
        String sessionId = sessions.create("EXAM", "workspace-exam", expiry);
        when(yuAuth.me("workspace-exam")).thenReturn(new YuAuthClient.Account(
                "1005", "demo_exam", "吴清扬", List.of("EXAM_DOCTOR"), "exam", expiry));
        when(yuAuth.mapDoctor("1005")).thenReturn(Optional.of(
                new YuAuthClient.DoctorMapping("3003", "ACTIVE")));

        SiteAuthDtos.AccountView account = service.session("EXAM", sessionId);

        assertThat(account).isNotNull();
        assertThat(account.accountId()).isEqualTo("1005");
        assertThat(account.doctorId()).isEqualTo("3003");
        assertThat(account.site()).isEqualTo("EXAM");
        assertThat(account.roles()).containsExactly("EXAM_DOCTOR");
    }

    @Test
    void invalidCrossSiteOrExpiredSessionReturnsNull() {
        String pharmacy = sessions.create("PHARMACY", "workspace-pharmacy", expiry);
        assertThat(service.session("EXAM", pharmacy)).isNull();
        verifyNoInteractions(yuAuth);

        String invalid = sessions.create("PHARMACY", "workspace-invalid", expiry);
        when(yuAuth.me("workspace-invalid")).thenThrow(new BizException(ErrorCode.UNAUTHORIZED));
        assertThat(service.session("PHARMACY", invalid)).isNull();
        assertThat(sessions.get(invalid)).isNull();

        String expired = sessions.create("EXAM", "workspace-expired", Instant.now().minusSeconds(1));
        assertThat(service.session("EXAM", expired)).isNull();
        verify(yuAuth, never()).me("workspace-expired");
    }

    @Test
    void sessionIsRejectedAndClearedWhenLiveTargetOrRoleIsRevoked() {
        String roleRevoked = sessions.create("PHARMACY", "workspace-role", expiry);
        when(yuAuth.me("workspace-role")).thenReturn(new YuAuthClient.Account(
                "1006", "pharm01", "罗星辰", List.of("ADMIN"), "pharmacy", expiry));
        assertThat(service.session("PHARMACY", roleRevoked)).isNull();
        assertThat(sessions.get(roleRevoked)).isNull();

        String targetChanged = sessions.create("EXAM", "workspace-target", expiry);
        when(yuAuth.me("workspace-target")).thenReturn(new YuAuthClient.Account(
                "1005", "demo_exam", "吴清扬", List.of("EXAM_DOCTOR"), "pharmacy", expiry));
        assertThat(service.session("EXAM", targetChanged)).isNull();
        assertThat(sessions.get(targetChanged)).isNull();
        verify(yuAuth, never()).mapDoctor(anyString());
    }

    @Test
    void logoutCallsYuInternalLogoutThenClearsLocalSession() {
        String sessionId = sessions.create("PHARMACY", "workspace-logout", expiry);
        doNothing().when(yuAuth).logout("workspace-logout");

        service.logout("PHARMACY", sessionId);

        verify(yuAuth).logout("workspace-logout");
        assertThat(sessions.get(sessionId)).isNull();
    }

    @Test
    void logoutKeepsLocalSessionWhenYuLogoutFails() {
        String sessionId = sessions.create("PHARMACY", "workspace-keep", expiry);
        doThrow(new BizException(ErrorCode.UNAVAILABLE, "余组统一身份退出失败"))
                .when(yuAuth).logout("workspace-keep");

        assertBiz(() -> service.logout("PHARMACY", sessionId), ErrorCode.UNAVAILABLE);
        assertThat(sessions.get(sessionId)).isNotNull();

        String cross = sessions.create("PHARMACY", "workspace-cross-site", expiry);
        service.logout("EXAM", cross);
        verify(yuAuth, never()).logout("workspace-cross-site");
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
