package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.PayerAccountView;
import com.carelink.li.dto.ref.PrescriptionView;
import com.carelink.li.dto.ref.RegistrationSummaryView;
import com.carelink.li.port.PrescriptionQueryPort;
import com.carelink.li.port.RegistrationSummaryPort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PharmacyPayerServiceTest {

    @Mock
    private PrescriptionQueryPort prescriptionQueryPort;
    @Mock
    private RegistrationSummaryPort registrationSummaryPort;
    @InjectMocks
    private PharmacyPayerService service;

    @Test
    void prefersPayerAccountAlreadyRecordedOnPrescription() {
        PrescriptionView prescription = prescription("RX1", "1001", "2001");
        prescription.setPayerUserId("3001");
        when(prescriptionQueryPort.getPrescription("RX1")).thenReturn(prescription);

        PayerAccountView result = service.resolve("RX1");

        assertThat(result).isEqualTo(new PayerAccountView("RX1", "3001", "PRESCRIPTION", true));
        verifyNoInteractions(registrationSummaryPort);
    }

    @Test
    void fallsBackToRegistrationAccountReturnedByR035() {
        when(prescriptionQueryPort.getPrescription("RX1")).thenReturn(prescription("RX1", "1001", "2001"));
        when(registrationSummaryPort.getSummary("1001", "2001")).thenReturn(
                summary("1001", "2001", "3001", "CHECKED_IN"));

        PayerAccountView result = service.resolve("RX1");

        assertThat(result).isEqualTo(new PayerAccountView("RX1", "3001", "REGISTRATION", true));
        verify(registrationSummaryPort).getSummary("1001", "2001");
    }

    @Test
    void returnsUnavailableWhenRegistrationHasNoAccountIdYet() {
        when(prescriptionQueryPort.getPrescription("RX1")).thenReturn(prescription("RX1", "1001", "2001"));
        when(registrationSummaryPort.getSummary("1001", "2001")).thenReturn(
                summary("1001", "2001", null, "CHECKED_IN"));

        PayerAccountView result = service.resolve("RX1");

        assertThat(result).isEqualTo(new PayerAccountView("RX1", null, null, false));
    }

    @Test
    void returnsUnavailableWhenRegistrationSummaryDoesNotExist() {
        when(prescriptionQueryPort.getPrescription("RX1")).thenReturn(prescription("RX1", "1001", "2001"));
        when(registrationSummaryPort.getSummary("1001", "2001")).thenReturn(null);

        PayerAccountView result = service.resolve("RX1");

        assertThat(result.available()).isFalse();
        assertThat(result.payerUserId()).isNull();
    }

    @Test
    void rejectsInconsistentRegistrationOrInvalidAccountIdAsUpstreamFailure() {
        when(prescriptionQueryPort.getPrescription("RX1")).thenReturn(prescription("RX1", "1001", "2001"));
        when(registrationSummaryPort.getSummary("1001", "2001")).thenReturn(
                summary("9999", "2001", "3001", "CHECKED_IN"));
        assertBiz(() -> service.resolve("RX1"), ErrorCode.UNAVAILABLE);

        when(registrationSummaryPort.getSummary("1001", "2001")).thenReturn(
                summary("1001", "2001", "not-a-number", "CHECKED_IN"));
        assertBiz(() -> service.resolve("RX1"), ErrorCode.UNAVAILABLE);
    }

    @Test
    void rejectsMissingOrMismatchedPrescription() {
        assertBiz(() -> service.resolve(" "), ErrorCode.INVALID);
        when(prescriptionQueryPort.getPrescription("RX1")).thenReturn(null);
        assertBiz(() -> service.resolve("RX1"), ErrorCode.NOT_FOUND);
        PrescriptionView other = prescription("RX2", "1001", "2001");
        when(prescriptionQueryPort.getPrescription("RX3")).thenReturn(other);
        assertBiz(() -> service.resolve("RX3"), ErrorCode.UNAVAILABLE);
    }

    private static PrescriptionView prescription(String prescriptionNo, String registrationId, String patientId) {
        PrescriptionView view = new PrescriptionView();
        view.setPrescriptionNo(prescriptionNo);
        view.setRegistrationId(registrationId);
        view.setPatientId(patientId);
        return view;
    }

    private static RegistrationSummaryView summary(String registrationId, String patientId,
                                                   String userId, String status) {
        RegistrationSummaryView view = new RegistrationSummaryView();
        view.setRegistrationId(registrationId);
        view.setPatientId(patientId);
        view.setUserId(userId);
        view.setStatus(status);
        return view;
    }

    private static void assertBiz(org.assertj.core.api.ThrowableAssert.ThrowingCallable call,
                                  ErrorCode expected) {
        assertThatThrownBy(call).isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).errorCode()).isEqualTo(expected));
    }
}
