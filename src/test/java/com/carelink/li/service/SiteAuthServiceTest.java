package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.SiteAuthDtos;
import com.carelink.li.entity.ExamDoctor;
import com.carelink.li.entity.Pharmacist;
import com.carelink.li.entity.SiteAccount;
import com.carelink.li.entity.SiteAccountSession;
import com.carelink.li.mapper.ExamDoctorMapper;
import com.carelink.li.mapper.PharmacistMapper;
import com.carelink.li.mapper.SiteAccountMapper;
import com.carelink.li.mapper.SiteAccountSessionMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SiteAuthServiceTest {

    @Mock private SiteAccountMapper accountMapper;
    @Mock private SiteAccountSessionMapper sessionMapper;
    @Mock private PharmacistMapper pharmacistMapper;
    @Mock private ExamDoctorMapper examDoctorMapper;

    private SiteAuthService service;

    @BeforeEach
    void setUp() {
        service = new SiteAuthService(accountMapper, sessionMapper, pharmacistMapper, examDoctorMapper);
    }

    @Test
    void onlyAdminCanCreateStaffAccount() {
        SiteAuthDtos.AccountView pharmacistActor = new SiteAuthDtos.AccountView(
                "11", "PHARMACY", "pharm01", "张药师", "41", "20", List.of("PHARMACIST"), true);
        SiteAuthDtos.CreateAccountRequest request = new SiteAuthDtos.CreateAccountRequest(
                "PHARMACY", "pharm02", "abc12345", "李药师", "PHARMACIST", "42");

        assertBiz(() -> service.createAccount(pharmacistActor, request), ErrorCode.FORBIDDEN);
        verifyNoInteractions(accountMapper, sessionMapper, pharmacistMapper, examDoctorMapper);
    }

    @Test
    void adminCreatesPharmacistAccountBoundToOnDutyDoctorId() {
        when(pharmacistMapper.selectOne(any())).thenReturn(pharmacist(41L, 20L, true));
        when(accountMapper.selectOne(any())).thenReturn(null);

        SiteAuthDtos.AccountView created = service.createAccount(admin(), new SiteAuthDtos.CreateAccountRequest(
                "PHARMACY", "pharm01", "abc12345", "张药师", "PHARMACIST", "41"));

        assertThat(created.site()).isEqualTo("PHARMACY");
        assertThat(created.roles()).containsExactly("PHARMACIST");
        assertThat(created.doctorId()).isEqualTo("41");
        assertThat(created.departmentId()).isEqualTo("20");
        ArgumentCaptor<SiteAccount> saved = ArgumentCaptor.forClass(SiteAccount.class);
        verify(accountMapper).insert(saved.capture());
        assertThat(saved.getValue().getPasswordHash()).isNotEqualTo("abc12345");
        assertThat(SitePasswordHasher.verify("abc12345", saved.getValue().getPasswordHash())).isTrue();
        assertThat(saved.getValue().getRoleCode()).isEqualTo("PHARMACIST");
    }

    @Test
    void adminCannotBeCreatedOnPharmacySiteAndMustNotBindDoctor() {
        assertBiz(() -> service.createAccount(admin(), new SiteAuthDtos.CreateAccountRequest(
                "PHARMACY", "admin01", "abc12345", "管理员", "ADMIN", null)), ErrorCode.INVALID);
        assertBiz(() -> service.createAccount(admin(), new SiteAuthDtos.CreateAccountRequest(
                "EXAM", "admin01", "abc12345", "管理员", "ADMIN", "31")), ErrorCode.INVALID);
        verifyNoInteractions(accountMapper);
    }

    @Test
    void offDutyExamDoctorCannotReceiveAccount() {
        ExamDoctor doctor = new ExamDoctor();
        doctor.setDoctorId(31L);
        doctor.setDepartmentId(30L);
        doctor.setOnDuty(false);
        when(examDoctorMapper.selectOne(any())).thenReturn(doctor);

        assertBiz(() -> service.createAccount(admin(), new SiteAuthDtos.CreateAccountRequest(
                "EXAM", "exam01", "abc12345", "李医生", "EXAM_DOCTOR", "31")), ErrorCode.FORBIDDEN);
        verify(accountMapper, never()).insert(any(SiteAccount.class));
    }

    @Test
    void loginReturnsTokenAndRolesAndHashesOnlyTheSessionToken() {
        SiteAccount account = account(41L, "PHARMACY", "pharm01", "abc12345", "PHARMACIST", 41L, 20L);
        when(accountMapper.selectOne(any())).thenReturn(account);
        when(pharmacistMapper.selectOne(any())).thenReturn(pharmacist(41L, 20L, true));

        SiteAuthDtos.LoginResult result = service.login("PHARMACY",
                new SiteAuthDtos.LoginRequest("pharm01", "abc12345"));

        assertThat(result.token()).isNotBlank();
        assertThat(result.account().roles()).containsExactly("PHARMACIST");
        assertThat(result.account().doctorId()).isEqualTo("41");
        ArgumentCaptor<SiteAccountSession> saved = ArgumentCaptor.forClass(SiteAccountSession.class);
        verify(sessionMapper).insert(saved.capture());
        assertThat(saved.getValue().getTokenHash()).isNotEqualTo(result.token()).hasSize(64);
        assertThat(saved.getValue().getSite()).isEqualTo("PHARMACY");
    }

    @Test
    void offDutyDoctorCannotLoginAndDisabledAccountCannotLogin() {
        SiteAccount account = account(41L, "PHARMACY", "pharm01", "abc12345", "PHARMACIST", 41L, 20L);
        when(accountMapper.selectOne(any())).thenReturn(account);
        when(pharmacistMapper.selectOne(any())).thenReturn(pharmacist(41L, 20L, false));
        assertBiz(() -> service.login("PHARMACY", new SiteAuthDtos.LoginRequest("pharm01", "abc12345")),
                ErrorCode.FORBIDDEN);

        account.setEnabled(false);
        assertBiz(() -> service.login("PHARMACY", new SiteAuthDtos.LoginRequest("pharm01", "abc12345")),
                ErrorCode.UNAUTHORIZED);
        verify(sessionMapper, never()).insert(any(SiteAccountSession.class));
    }

    @Test
    void submittedDoctorIdMustMatchLoggedInDoctor() {
        SiteAuthDtos.AccountView actor = new SiteAuthDtos.AccountView(
                "11", "PHARMACY", "pharm01", "张药师", "41", "20", List.of("PHARMACIST"), true);
        SiteAuthService.requireSubmittedDoctor(actor, " 41 ");
        assertBiz(() -> SiteAuthService.requireSubmittedDoctor(actor, "42"), ErrorCode.FORBIDDEN);
        SiteAuthDtos.AccountView admin = admin();
        assertBiz(() -> SiteAuthService.requireSubmittedDoctor(admin, "41"), ErrorCode.FORBIDDEN);
    }

    @Test
    void lastAdminCannotBeDisabledByAnotherAdmin() {
        SiteAuthDtos.AccountView actor = admin();
        SiteAccount target = account(900L, "EXAM", "admin01", "abc12345", "ADMIN", null, null);
        target.setId(901L);
        when(accountMapper.selectById(901L)).thenReturn(target);
        when(accountMapper.selectCount(any())).thenReturn(1L);

        assertBiz(() -> service.setEnabled(actor, "901", new SiteAuthDtos.AccountStatusRequest(false)),
                ErrorCode.CONFLICT);
        verify(accountMapper, never()).updateById(any(SiteAccount.class));
    }

    @Test
    void bootstrapAdminRequiresBothCredentialsAndIsCreatedWithoutDoctorProfile() {
        service.ensureBootstrapAdmin("", "", "");
        verifyNoInteractions(accountMapper, sessionMapper);

        when(accountMapper.selectOne(any())).thenReturn(null);
        service.ensureBootstrapAdmin("rootadmin", "abc12345", "系统管理员");

        ArgumentCaptor<SiteAccount> saved = ArgumentCaptor.forClass(SiteAccount.class);
        verify(accountMapper).insert(saved.capture());
        assertThat(saved.getValue().getRoleCode()).isEqualTo("ADMIN");
        assertThat(saved.getValue().getSite()).isEqualTo("EXAM");
        assertThat(saved.getValue().getDoctorId()).isNull();
        assertThat(saved.getValue().getDepartmentId()).isNull();
        assertThat(SitePasswordHasher.verify("abc12345", saved.getValue().getPasswordHash())).isTrue();
    }

    private static SiteAuthDtos.AccountView admin() {
        return new SiteAuthDtos.AccountView("900", "EXAM", "rootadmin", "系统管理员", null, null,
                List.of("ADMIN"), true);
    }

    private static SiteAccount account(long id, String site, String username, String password,
                                       String role, Long doctorId, Long departmentId) {
        SiteAccount account = new SiteAccount();
        account.setId(id);
        account.setSite(site);
        account.setUsername(username);
        account.setPasswordHash(SitePasswordHasher.hash(password));
        account.setDisplayName("测试人员");
        account.setRoleCode(role);
        account.setDoctorId(doctorId);
        account.setDepartmentId(departmentId);
        account.setEnabled(true);
        account.setCreatedAt(Instant.now());
        account.setUpdatedAt(Instant.now());
        return account;
    }

    private static Pharmacist pharmacist(long doctorId, long departmentId, boolean onDuty) {
        Pharmacist pharmacist = new Pharmacist();
        pharmacist.setDoctorId(doctorId);
        pharmacist.setDepartmentId(departmentId);
        pharmacist.setOnDuty(onDuty);
        return pharmacist;
    }

    private static void assertBiz(Runnable action, ErrorCode code) {
        assertThatThrownBy(action::run).isInstanceOf(BizException.class)
                .extracting(error -> ((BizException) error).errorCode()).isEqualTo(code);
    }
}
