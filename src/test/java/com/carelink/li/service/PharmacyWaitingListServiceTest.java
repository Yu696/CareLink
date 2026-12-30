package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.PharmacyWaitingCandidatePage;
import com.carelink.li.dto.PharmacyWaitingCandidateView;
import com.carelink.li.dto.ref.PharmacyCheckInPage;
import com.carelink.li.dto.ref.PharmacyCheckInView;
import com.carelink.li.entity.PharmacyQueue;
import com.carelink.li.mapper.PharmacyQueueMapper;
import com.carelink.li.port.PharmacyCheckInListPort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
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
class PharmacyWaitingListServiceTest {

    @Mock
    private PharmacyCheckInListPort checkInListPort;
    @Mock
    private PharmacyQueueMapper queueMapper;
    @InjectMocks
    private PharmacyWaitingListService service;

    @Test
    void mapsCheckInsAndMarksPrescriptionsAlreadyInLocalQueue() {
        PharmacyCheckInView first = checkIn("RX1", "7001", "5001", "演示患者甲", "2026-12-30T08:00:00Z");
        PharmacyCheckInView second = checkIn("RX2", "7002", "5002", null, "2026-12-30T08:05:00Z");
        when(checkInListPort.listCheckedIn(1, 20)).thenReturn(
                new PharmacyCheckInPage(List.of(first, second), 1, 20, 2));
        PharmacyQueue queued = new PharmacyQueue();
        queued.setPrescriptionNo("RX1");
        queued.setQueueState("WAITING");
        when(queueMapper.selectList(any())).thenReturn(List.of(queued));

        PharmacyWaitingCandidatePage page = service.list(1, 20);

        assertThat(page.page()).isEqualTo(1);
        assertThat(page.size()).isEqualTo(20);
        assertThat(page.total()).isEqualTo(2);
        assertThat(page.items()).extracting(PharmacyWaitingCandidateView::prescriptionNo)
                .containsExactly("RX1", "RX2");
        assertThat(page.items().get(0).enqueued()).isTrue();
        assertThat(page.items().get(0).queueState()).isEqualTo("WAITING");
        assertThat(page.items().get(0).patientName()).isEqualTo("演示患者甲");
        assertThat(page.items().get(1).enqueued()).isFalse();
        assertThat(page.items().get(1).queueState()).isNull();
        assertThat(page.items().get(1).checkedInAt()).isEqualTo(Instant.parse("2026-12-30T08:05:00Z"));
    }

    @Test
    void emptyCheckInPageDoesNotQueryLocalQueue() {
        when(checkInListPort.listCheckedIn(2, 10))
                .thenReturn(new PharmacyCheckInPage(List.of(), 2, 10, 0));

        PharmacyWaitingCandidatePage page = service.list(2, 10);

        assertThat(page.items()).isEmpty();
        assertThat(page.total()).isZero();
        assertThat(page.page()).isEqualTo(2);
        verify(queueMapper, never()).selectList(any());
    }

    @Test
    void rejectsInvalidPagingBeforeCallingShen() {
        assertBiz(() -> service.list(0, 20), ErrorCode.INVALID);
        assertBiz(() -> service.list(1, 0), ErrorCode.INVALID);
        assertBiz(() -> service.list(1, 101), ErrorCode.INVALID);
        verifyNoInteractions(checkInListPort, queueMapper);
    }

    @Test
    void rejectsIncompleteOrInconsistentUpstreamRows() {
        when(checkInListPort.listCheckedIn(1, 20)).thenReturn(new PharmacyCheckInPage(
                List.of(checkIn("RX1", "7001", "5001", "演示患者甲", null)), 1, 20, 1));
        assertBiz(() -> service.list(1, 20), ErrorCode.UNAVAILABLE);

        PharmacyCheckInView notCheckedIn = checkIn("RX1", "7001", "5001", "演示患者甲",
                "2026-12-30T08:00:00Z");
        notCheckedIn.setCheckInStatus("NOT_CHECKED_IN");
        when(checkInListPort.listCheckedIn(1, 20)).thenReturn(
                new PharmacyCheckInPage(List.of(notCheckedIn), 1, 20, 1));
        assertBiz(() -> service.list(1, 20), ErrorCode.UNAVAILABLE);
    }

    @Test
    void nullUpstreamPageIsUnavailable() {
        when(checkInListPort.listCheckedIn(1, 20)).thenReturn(null);

        assertBiz(() -> service.list(1, 20), ErrorCode.UNAVAILABLE);
        verifyNoInteractions(queueMapper);
    }

    private static PharmacyCheckInView checkIn(String prescriptionNo, String registrationId, String patientId,
                                                String patientName, String checkedInAt) {
        PharmacyCheckInView view = new PharmacyCheckInView();
        view.setPrescriptionNo(prescriptionNo);
        view.setRegistrationId(registrationId);
        view.setPatientId(patientId);
        view.setPatientName(patientName);
        view.setCheckInStatus("CHECKED_IN");
        view.setCheckedInAt(checkedInAt);
        view.setPharmacyStatus("CHECKED_IN");
        return view;
    }

    private static void assertBiz(org.assertj.core.api.ThrowableAssert.ThrowingCallable call,
                                  ErrorCode expected) {
        assertThatThrownBy(call).isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).errorCode()).isEqualTo(expected));
    }
}
