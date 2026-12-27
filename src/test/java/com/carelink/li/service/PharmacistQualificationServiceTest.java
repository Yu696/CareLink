package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.ref.DoctorBriefView;
import com.carelink.li.entity.Pharmacist;
import com.carelink.li.mapper.PharmacistMapper;
import com.carelink.li.port.StaffDirectoryPort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PharmacistQualificationServiceTest {

    @Mock
    private PharmacistMapper pharmacistMapper;
    @Mock
    private StaffDirectoryPort staffDirectoryPort;
    @InjectMocks
    private PharmacistQualificationService service;

    @Test
    void onDutyLocalPharmacistConfirmedByYuDirectoryPasses() {
        when(pharmacistMapper.selectOne(any())).thenReturn(local(41L, 30L, true));
        when(staffDirectoryPort.findDoctor("41", "PHARMACIST", "30"))
                .thenReturn(Optional.of(doctor("41", "ACTIVE", department("30"))));

        long id = service.requireOnDutyPharmacist(" 41 ");

        assertThat(id).isEqualTo(41L);
        verify(staffDirectoryPort).findDoctor("41", "PHARMACIST", "30");
    }

    @Test
    void pharmacistExtensionMustExistBeOnDutyAndHaveDepartment() {
        when(pharmacistMapper.selectOne(any())).thenReturn(null);
        assertBiz(() -> service.requireOnDutyPharmacist("41"), ErrorCode.FORBIDDEN);
        verifyNoInteractions(staffDirectoryPort);

        when(pharmacistMapper.selectOne(any())).thenReturn(local(41L, 30L, false));
        assertBiz(() -> service.requireOnDutyPharmacist("41"), ErrorCode.FORBIDDEN);
        verifyNoInteractions(staffDirectoryPort);

        when(pharmacistMapper.selectOne(any())).thenReturn(local(41L, 30L, true));
        when(staffDirectoryPort.findDoctor(any(), any(), any())).thenReturn(Optional.empty());
        assertBiz(() -> service.requireOnDutyPharmacist("41"), ErrorCode.FORBIDDEN);
    }

    @Test
    void missingDepartmentInLocalExtensionIsForbidden() {
        when(pharmacistMapper.selectOne(any())).thenReturn(local(41L, null, true));

        assertBiz(() -> service.requireOnDutyPharmacist("41"), ErrorCode.FORBIDDEN);
        verifyNoInteractions(staffDirectoryPort);
    }

    @Test
    void yuDirectoryEmptyOrNullMeansNoQualification() {
        when(pharmacistMapper.selectOne(any())).thenReturn(local(41L, 30L, true));

        when(staffDirectoryPort.findDoctor("41", "PHARMACIST", "30")).thenReturn(Optional.empty());
        assertBiz(() -> service.requireOnDutyPharmacist("41"), ErrorCode.FORBIDDEN);

        when(staffDirectoryPort.findDoctor("41", "PHARMACIST", "30")).thenReturn(null);
        assertBiz(() -> service.requireOnDutyPharmacist("41"), ErrorCode.FORBIDDEN);
    }

    @Test
    void yuDirectoryStatusMustBeActive() {
        when(pharmacistMapper.selectOne(any())).thenReturn(local(41L, 30L, true));
        for (String status : Arrays.asList("LEFT", "INACTIVE", null)) {
            when(staffDirectoryPort.findDoctor("41", "PHARMACIST", "30"))
                    .thenReturn(Optional.of(doctor("41", status, department("30"))));
            assertBiz(() -> service.requireOnDutyPharmacist("41"), ErrorCode.FORBIDDEN);
        }
    }

    @Test
    void yuDirectoryMustContainLocalPharmacyDepartment() {
        when(pharmacistMapper.selectOne(any())).thenReturn(local(41L, 30L, true));

        when(staffDirectoryPort.findDoctor("41", "PHARMACIST", "30"))
                .thenReturn(Optional.of(doctor("41", "ACTIVE", department("99"))));
        assertBiz(() -> service.requireOnDutyPharmacist("41"), ErrorCode.FORBIDDEN);

        when(staffDirectoryPort.findDoctor("41", "PHARMACIST", "30"))
                .thenReturn(Optional.of(new DoctorBriefView("41", "药师甲", null, null, null, "ACTIVE", null)));
        assertBiz(() -> service.requireOnDutyPharmacist("41"), ErrorCode.FORBIDDEN);

        when(staffDirectoryPort.findDoctor("41", "PHARMACIST", "30"))
                .thenReturn(Optional.of(new DoctorBriefView("41", "药师甲", null, null, null, "ACTIVE",
                        List.of(doctor("41", "ACTIVE", department("30")).departments().get(0)))));
        assertThat(service.requireOnDutyPharmacist("41")).isEqualTo(41L);
    }

    @Test
    void mismatchedDoctorReturnedByDirectoryIsUpstreamFailure() {
        when(pharmacistMapper.selectOne(any())).thenReturn(local(41L, 30L, true));
        when(staffDirectoryPort.findDoctor("41", "PHARMACIST", "30"))
                .thenReturn(Optional.of(doctor("99", "ACTIVE", department("30"))));

        assertBiz(() -> service.requireOnDutyPharmacist("41"), ErrorCode.UNAVAILABLE);
    }

    @Test
    void externalDirectoryFailurePropagatesInsteadOfPassing() {
        when(pharmacistMapper.selectOne(any())).thenReturn(local(41L, 30L, true));
        when(staffDirectoryPort.findDoctor("41", "PHARMACIST", "30"))
                .thenThrow(new BizException(ErrorCode.UNAVAILABLE, "余组人员目录暂不可用"));

        assertBiz(() -> service.requireOnDutyPharmacist("41"), ErrorCode.UNAVAILABLE);
    }

    @Test
    void malformedDoctorIdsAreRejectedBeforeAnyLookup() {
        for (String bad : Arrays.asList(null, "", "  ", "abc", "0", "-1", "1.5", "9223372036854775808")) {
            assertBiz(() -> service.requireOnDutyPharmacist(bad), ErrorCode.INVALID);
        }
        verifyNoInteractions(pharmacistMapper, staffDirectoryPort);
        verify(pharmacistMapper, never()).insert(any(Pharmacist.class));
    }

    private static Pharmacist local(Long doctorId, Long departmentId, boolean onDuty) {
        Pharmacist pharmacist = new Pharmacist();
        pharmacist.setId(1L);
        pharmacist.setDoctorId(doctorId);
        pharmacist.setDepartmentId(departmentId);
        pharmacist.setOnDuty(onDuty);
        return pharmacist;
    }

    private static DoctorBriefView doctor(String doctorId, String status, DoctorBriefView.Department... departments) {
        return new DoctorBriefView(doctorId, "药师甲", "主管药师", null, List.of("药学"),
                status, List.of(departments));
    }

    private static DoctorBriefView.Department department(String departmentId) {
        return new DoctorBriefView.Department(departmentId, "药学部", true, null);
    }

    private static void assertBiz(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call).isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException biz = (BizException) e;
                    assertThat(biz.errorCode()).isEqualTo(expected);
                    assertThat(biz.httpStatus()).isEqualTo(expected.httpStatus());
                    assertThat(biz.code()).isEqualTo(expected.code());
                });
    }
}
