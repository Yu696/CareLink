package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.OutpatientPrescriptionView;
import com.carelink.li.dto.ref.DoctorBriefView;
import com.carelink.li.dto.ref.PrescriptionItemView;
import com.carelink.li.dto.ref.PrescriptionView;
import com.carelink.li.port.PrescriptionQueryPort;
import com.carelink.li.port.StaffDirectoryPort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PharmacyPrescriptionServiceTest {

    @Mock
    private PrescriptionQueryPort prescriptionQueryPort;
    @Mock
    private StaffDirectoryPort staffDirectoryPort;
    @InjectMocks
    private PharmacyPrescriptionService service;

    @Test
    void returnsOutpatientPrescriptionItemsAndDisplayNames() {
        PrescriptionView prescription = prescription("RX1");
        when(prescriptionQueryPort.getPrescription("RX1")).thenReturn(prescription);
        when(staffDirectoryPort.findDoctor("101", null, null)).thenReturn(Optional.of(
                new DoctorBriefView("101", "测试门诊医生", "主治医师", "内科", List.of("内科"),
                        "ACTIVE", List.of(new DoctorBriefView.Department("30", "内科门诊", true, true)))));

        OutpatientPrescriptionView view = service.get("RX1");

        assertThat(view.prescriptionNo()).isEqualTo("RX1");
        assertThat(view.doctorId()).isEqualTo("101");
        assertThat(view.doctorName()).isEqualTo("测试门诊医生");
        assertThat(view.departmentId()).isEqualTo("30");
        assertThat(view.departmentName()).isEqualTo("内科门诊");
        assertThat(view.diagnosis()).isEqualTo("急性扁桃体炎");
        assertThat(view.items()).singleElement().satisfies(item -> {
            assertThat(item.drugId()).isEqualTo("5");
            assertThat(item.drugName()).isEqualTo("阿莫西林胶囊");
            assertThat(item.drugUsage()).isEqualTo("口服，每次 0.5g，每日 3 次");
            assertThat(item.drugNumber()).isEqualByComparingTo("2");
            assertThat(item.drugPrice()).isEqualByComparingTo("18.50");
            assertThat(item.amount()).isEqualByComparingTo("37");
        });
        verify(staffDirectoryPort).findDoctor("101", null, null);
    }

    @Test
    void keepsItemsWhenDoctorNameCannotBeResolved() {
        when(prescriptionQueryPort.getPrescription("RX1")).thenReturn(prescription("RX1"));
        when(staffDirectoryPort.findDoctor("101", null, null)).thenReturn(Optional.empty());

        OutpatientPrescriptionView view = service.get("RX1");

        assertThat(view.doctorId()).isEqualTo("101");
        assertThat(view.doctorName()).isNull();
        assertThat(view.departmentName()).isNull();
        assertThat(view.items()).hasSize(1);
    }

    @Test
    void keepsItemsWhenDoctorDirectoryIsUnavailable() {
        when(prescriptionQueryPort.getPrescription("RX1")).thenReturn(prescription("RX1"));
        when(staffDirectoryPort.findDoctor("101", null, null))
                .thenThrow(new BizException(ErrorCode.UNAVAILABLE, "余组人员目录暂不可用"));

        OutpatientPrescriptionView view = service.get("RX1");

        assertThat(view.doctorName()).isNull();
        assertThat(view.items()).singleElement()
                .extracting(OutpatientPrescriptionView.Item::drugName).isEqualTo("阿莫西林胶囊");
    }

    @Test
    void missingDoctorIdDoesNotCallDirectoryAndNullOrEmptyItemsStaySafe() {
        PrescriptionView prescription = prescription("RX1");
        prescription.setDoctorId(null);
        prescription.setItems(null);
        when(prescriptionQueryPort.getPrescription("RX1")).thenReturn(prescription);

        OutpatientPrescriptionView view = service.get("RX1");

        assertThat(view.doctorName()).isNull();
        assertThat(view.items()).isEmpty();
        verifyNoInteractions(staffDirectoryPort);
    }

    @Test
    void rejectsMissingMismatchedOrInvalidPrescription() {
        assertBiz(() -> service.get(" "), ErrorCode.INVALID);
        when(prescriptionQueryPort.getPrescription("RX1")).thenReturn(null);
        assertBiz(() -> service.get("RX1"), ErrorCode.NOT_FOUND);
        PrescriptionView other = prescription("RX2");
        when(prescriptionQueryPort.getPrescription("RX3")).thenReturn(other);
        assertBiz(() -> service.get("RX3"), ErrorCode.UNAVAILABLE);
    }

    private static PrescriptionView prescription(String prescriptionNo) {
        PrescriptionView view = new PrescriptionView();
        view.setPrescriptionNo(prescriptionNo);
        view.setDoctorId("101");
        view.setDepartmentId("30");
        view.setDiagnosis("急性扁桃体炎");
        view.setPharmacyStatus("CHECKED_IN");
        PrescriptionItemView item = new PrescriptionItemView();
        item.setPrescriptionItemId("10001");
        item.setDrugId("5");
        item.setDrugName("阿莫西林胶囊");
        item.setDrugUsage("口服，每次 0.5g，每日 3 次");
        item.setDrugNumber(new BigDecimal("2"));
        item.setDrugPrice(new BigDecimal("18.50"));
        item.setAmount(new BigDecimal("37.00"));
        view.setItems(List.of(item));
        return view;
    }

    private static void assertBiz(org.assertj.core.api.ThrowableAssert.ThrowingCallable call,
                                  ErrorCode expected) {
        assertThatThrownBy(call).isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).errorCode()).isEqualTo(expected));
    }
}
