package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.PharmacyQueueCallRequest;
import com.carelink.li.dto.PharmacyQueueEnqueueRequest;
import com.carelink.li.dto.PharmacyQueueEntryView;
import com.carelink.li.dto.PharmacyQueueListResponse;
import com.carelink.li.dto.ref.PharmacyCheckInView;
import com.carelink.li.dto.ref.PrescriptionView;
import com.carelink.li.entity.IdempotencyRecord;
import com.carelink.li.entity.PharmacyQueue;
import com.carelink.li.mapper.IdempotencyRecordMapper;
import com.carelink.li.mapper.PharmacyQueueMapper;
import com.carelink.li.port.PharmacyCheckInPort;
import com.carelink.li.port.PrescriptionQueryPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PharmacyQueueServiceTest {

    private static final String PRESCRIPTION_NO = "CF20261221001";
    private static final String KEY = "key-0001";

    @Mock
    private PharmacyQueueMapper queueMapper;
    @Mock
    private IdempotencyRecordMapper recordMapper;
    @Mock
    private PharmacyCheckInPort checkInPort;
    @Mock
    private PrescriptionQueryPort prescriptionPort;
    @Mock
    private PharmacistQualificationService qualificationService;

    private ObjectMapper objectMapper;
    private IdempotencyService idempotencyService;
    private PharmacyQueueService service;

    @BeforeEach
    void setUp() {
        objectMapper = JsonMapper.builder()
                .addModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .build();
        idempotencyService = new IdempotencyService(recordMapper, objectMapper);
        service = new PharmacyQueueService(queueMapper, idempotencyService, checkInPort, prescriptionPort,
                qualificationService);
    }

    // ------------------------------------------------------------------ enqueue

    @Test
    void enqueueSuccessUsesShenCheckedInAtAndPersistsWaitingRow() {
        when(checkInPort.getCheckIn(PRESCRIPTION_NO)).thenReturn(checkedIn(PRESCRIPTION_NO));
        when(prescriptionPort.getPrescription(PRESCRIPTION_NO)).thenReturn(prescription(PRESCRIPTION_NO));
        when(queueMapper.selectMaxQueueNumber()).thenReturn(2);

        PharmacyQueueEntryView view = service.enqueue(KEY, new PharmacyQueueEnqueueRequest(PRESCRIPTION_NO));

        assertThat(view.prescriptionNo()).isEqualTo(PRESCRIPTION_NO);
        assertThat(view.registrationId()).isEqualTo("1001");
        assertThat(view.patientId()).isEqualTo("88");
        assertThat(view.queueNumber()).isEqualTo(3);
        assertThat(view.queueState()).isEqualTo("WAITING");
        assertThat(view.checkInTime()).isEqualTo(Instant.parse("2026-12-21T08:10:00Z"));
        assertThat(view.callTime()).isNull();
        assertThat(view.pharmacistId()).isNull();
        assertThat(view.createdAt()).isNotNull();
        assertThat(view.updatedAt()).isEqualTo(view.createdAt());

        ArgumentCaptor<PharmacyQueue> queueCaptor = ArgumentCaptor.forClass(PharmacyQueue.class);
        verify(queueMapper).insert(queueCaptor.capture());
        PharmacyQueue inserted = queueCaptor.getValue();
        assertThat(inserted.getPrescriptionNo()).isEqualTo(PRESCRIPTION_NO);
        assertThat(inserted.getRegistrationId()).isEqualTo(1001L);
        assertThat(inserted.getPatientId()).isEqualTo(88L);
        assertThat(inserted.getQueueNumber()).isEqualTo(3);
        assertThat(inserted.getQueueState()).isEqualTo("WAITING");
        assertThat(inserted.getCheckInTime()).isEqualTo(Instant.parse("2026-12-21T08:10:00Z"));
        assertThat(inserted.getCallTime()).isNull();
        assertThat(inserted.getPharmacistId()).isNull();
        assertThat(inserted.getFinishTime()).isNull();
        verify(queueMapper, never()).updateById(any(PharmacyQueue.class));

        ArgumentCaptor<IdempotencyRecord> recordCaptor = ArgumentCaptor.forClass(IdempotencyRecord.class);
        verify(recordMapper).insert(recordCaptor.capture());
        IdempotencyRecord record = recordCaptor.getValue();
        assertThat(record.getCaller()).isEqualTo("li-pharmacy-workstation");
        assertThat(record.getAction()).isEqualTo("LI-WS-05");
        assertThat(record.getIdempotencyKey()).isEqualTo(KEY);
        assertThat(record.getRequestHash())
                .isEqualTo(idempotencyService.hash(new PharmacyQueueService.EnqueueFingerprint(PRESCRIPTION_NO)));
        assertThat(record.getResponseBody()).contains(PRESCRIPTION_NO).contains("WAITING");
        assertThat(record.getCreatedAt()).isNotNull();
    }

    @Test
    void enqueueFirstQueueNumberIsOneWhenTableEmpty() {
        when(checkInPort.getCheckIn(PRESCRIPTION_NO)).thenReturn(checkedIn(PRESCRIPTION_NO));
        when(prescriptionPort.getPrescription(PRESCRIPTION_NO)).thenReturn(prescription(PRESCRIPTION_NO));
        when(queueMapper.selectMaxQueueNumber()).thenReturn(null);

        PharmacyQueueEntryView view = service.enqueue(KEY, new PharmacyQueueEnqueueRequest("  " + PRESCRIPTION_NO + "  "));

        assertThat(view.queueNumber()).isEqualTo(1);
        verify(queueMapper).insert(any(PharmacyQueue.class));
    }

    @Test
    void enqueueRetryForExistingPrescriptionReturnsSameRowWithoutRequeueOrShenCall() {
        PharmacyQueue existing = queue(10L, PRESCRIPTION_NO, 1001L, 88L, 3, "WAITING",
                Instant.parse("2026-12-21T08:10:00Z"), null, null);
        when(queueMapper.selectOne(any())).thenReturn(existing);

        PharmacyQueueEntryView view = service.enqueue("another-key", new PharmacyQueueEnqueueRequest(PRESCRIPTION_NO));

        assertThat(view.id()).isEqualTo("10");
        assertThat(view.queueNumber()).isEqualTo(3);
        assertThat(view.queueState()).isEqualTo("WAITING");
        assertThat(view.checkInTime()).isEqualTo(Instant.parse("2026-12-21T08:10:00Z"));
        verifyNoInteractions(checkInPort, prescriptionPort, qualificationService);
        verify(queueMapper, never()).insert(any(PharmacyQueue.class));
        verify(queueMapper, never()).selectMaxQueueNumber();
        verify(queueMapper, never()).updateById(any(PharmacyQueue.class));
    }

    @Test
    void enqueueSameIdempotencyKeyReplaysStoredResultWithoutSideEffects() throws Exception {
        PharmacyQueueEntryView stored = view("10", PRESCRIPTION_NO, 3, "CALLING");
        IdempotencyRecord record = record("li-pharmacy-workstation", "LI-WS-05", KEY,
                idempotencyService.hash(new PharmacyQueueService.EnqueueFingerprint(PRESCRIPTION_NO)), stored);
        when(recordMapper.selectOne(any())).thenReturn(record);

        PharmacyQueueEntryView replay = service.enqueue(KEY, new PharmacyQueueEnqueueRequest(PRESCRIPTION_NO));

        assertThat(replay).isEqualTo(stored);
        verifyNoInteractions(checkInPort, prescriptionPort, qualificationService, queueMapper);
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    @Test
    void enqueueSameKeyWithDifferentPrescriptionIsConflict() throws Exception {
        IdempotencyRecord record = record("li-pharmacy-workstation", "LI-WS-05", KEY,
                idempotencyService.hash(new PharmacyQueueService.EnqueueFingerprint("CF-OTHER")),
                view("10", "CF-OTHER", 3, "WAITING"));
        when(recordMapper.selectOne(any())).thenReturn(record);

        assertBiz(() -> service.enqueue(KEY, new PharmacyQueueEnqueueRequest(PRESCRIPTION_NO)), ErrorCode.CONFLICT);
        verifyNoInteractions(checkInPort, prescriptionPort, qualificationService, queueMapper);
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    @Test
    void enqueueRequiresIdempotencyKeyAndPrescriptionNo() {
        assertBiz(() -> service.enqueue(null, new PharmacyQueueEnqueueRequest(PRESCRIPTION_NO)), ErrorCode.INVALID);
        assertBiz(() -> service.enqueue("   ", new PharmacyQueueEnqueueRequest(PRESCRIPTION_NO)), ErrorCode.INVALID);
        assertBiz(() -> service.enqueue("k".repeat(65), new PharmacyQueueEnqueueRequest(PRESCRIPTION_NO)),
                ErrorCode.INVALID);
        verifyNoInteractions(checkInPort, prescriptionPort, qualificationService, queueMapper, recordMapper);

        assertBiz(() -> service.enqueue(KEY, null), ErrorCode.INVALID);
        assertBiz(() -> service.enqueue(KEY, new PharmacyQueueEnqueueRequest(null)), ErrorCode.INVALID);
        assertBiz(() -> service.enqueue(KEY, new PharmacyQueueEnqueueRequest("   ")), ErrorCode.INVALID);
        assertBiz(() -> service.enqueue(KEY, new PharmacyQueueEnqueueRequest("C".repeat(33))), ErrorCode.INVALID);
        verifyNoInteractions(checkInPort, prescriptionPort, qualificationService, queueMapper, recordMapper);
    }

    @Test
    void enqueueRejectsNotCheckedInOrMissingCheckIn() {
        PharmacyCheckInView notChecked = checkedIn(PRESCRIPTION_NO);
        notChecked.setCheckInStatus("NOT_CHECKED_IN");
        when(checkInPort.getCheckIn(PRESCRIPTION_NO)).thenReturn(notChecked);
        assertBiz(() -> service.enqueue(KEY, new PharmacyQueueEnqueueRequest(PRESCRIPTION_NO)),
                ErrorCode.UNPROCESSABLE);

        when(checkInPort.getCheckIn(PRESCRIPTION_NO)).thenReturn(null);
        assertBiz(() -> service.enqueue(KEY, new PharmacyQueueEnqueueRequest(PRESCRIPTION_NO)),
                ErrorCode.UNPROCESSABLE);

        verifyNoInteractions(prescriptionPort);
        verifyNoQueueWrites();
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    @Test
    void enqueueRejectsInvalidUpstreamCheckInTimeOrPrescriptionNoMismatch() {
        PharmacyCheckInView badTime = checkedIn(PRESCRIPTION_NO);
        badTime.setCheckedInAt("2026-12-21 16:10:00");
        when(checkInPort.getCheckIn(PRESCRIPTION_NO)).thenReturn(badTime);
        assertBiz(() -> service.enqueue(KEY, new PharmacyQueueEnqueueRequest(PRESCRIPTION_NO)),
                ErrorCode.UNAVAILABLE);

        PharmacyCheckInView missingTime = checkedIn(PRESCRIPTION_NO);
        missingTime.setCheckedInAt(null);
        when(checkInPort.getCheckIn(PRESCRIPTION_NO)).thenReturn(missingTime);
        assertBiz(() -> service.enqueue(KEY, new PharmacyQueueEnqueueRequest(PRESCRIPTION_NO)),
                ErrorCode.UNAVAILABLE);

        PharmacyCheckInView otherNo = checkedIn(PRESCRIPTION_NO);
        otherNo.setPrescriptionNo("CF-OTHER");
        when(checkInPort.getCheckIn(PRESCRIPTION_NO)).thenReturn(otherNo);
        assertBiz(() -> service.enqueue(KEY, new PharmacyQueueEnqueueRequest(PRESCRIPTION_NO)),
                ErrorCode.UNAVAILABLE);

        verifyNoInteractions(prescriptionPort);
        verifyNoQueueWrites();
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    @Test
    void enqueueRejectsMissingPrescriptionAndIncompleteOrConflictingPrescriptionData() {
        when(checkInPort.getCheckIn(PRESCRIPTION_NO)).thenReturn(checkedIn(PRESCRIPTION_NO));

        when(prescriptionPort.getPrescription(PRESCRIPTION_NO)).thenReturn(null);
        assertBiz(() -> service.enqueue(KEY, new PharmacyQueueEnqueueRequest(PRESCRIPTION_NO)), ErrorCode.NOT_FOUND);

        PrescriptionView missingPatient = prescription(PRESCRIPTION_NO);
        missingPatient.setPatientId(null);
        when(prescriptionPort.getPrescription(PRESCRIPTION_NO)).thenReturn(missingPatient);
        assertBiz(() -> service.enqueue(KEY, new PharmacyQueueEnqueueRequest(PRESCRIPTION_NO)),
                ErrorCode.UNAVAILABLE);

        PrescriptionView badPatient = prescription(PRESCRIPTION_NO);
        badPatient.setPatientId("not-a-number");
        when(prescriptionPort.getPrescription(PRESCRIPTION_NO)).thenReturn(badPatient);
        assertBiz(() -> service.enqueue(KEY, new PharmacyQueueEnqueueRequest(PRESCRIPTION_NO)),
                ErrorCode.UNAVAILABLE);

        PrescriptionView otherNo = prescription(PRESCRIPTION_NO);
        otherNo.setPrescriptionNo("CF-OTHER");
        when(prescriptionPort.getPrescription(PRESCRIPTION_NO)).thenReturn(otherNo);
        assertBiz(() -> service.enqueue(KEY, new PharmacyQueueEnqueueRequest(PRESCRIPTION_NO)),
                ErrorCode.UNAVAILABLE);

        PrescriptionView registrationConflict = prescription(PRESCRIPTION_NO);
        registrationConflict.setRegistrationId("2002");
        when(prescriptionPort.getPrescription(PRESCRIPTION_NO)).thenReturn(registrationConflict);
        assertBiz(() -> service.enqueue(KEY, new PharmacyQueueEnqueueRequest(PRESCRIPTION_NO)),
                ErrorCode.UNAVAILABLE);

        verifyNoQueueWrites();
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    @Test
    void enqueueRejectsPrescriptionInFinalPharmacyStatus() {
        when(checkInPort.getCheckIn(PRESCRIPTION_NO)).thenReturn(checkedIn(PRESCRIPTION_NO));
        for (String status : List.of("DISPENSED", "REJECTED", "RETURNED", "CANCELLED")) {
            PrescriptionView rx = prescription(PRESCRIPTION_NO);
            rx.setPharmacyStatus(status);
            when(prescriptionPort.getPrescription(PRESCRIPTION_NO)).thenReturn(rx);
            assertBiz(() -> service.enqueue(KEY, new PharmacyQueueEnqueueRequest(PRESCRIPTION_NO)),
                    ErrorCode.CONFLICT);
        }
        verifyNoQueueWrites();
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    @Test
    void enqueuePropagatesExternalGatewayFailureAsUnavailable() {
        when(checkInPort.getCheckIn(PRESCRIPTION_NO))
                .thenThrow(new BizException(ErrorCode.UNAVAILABLE, "沈组药房签到查询暂不可用"));

        assertBiz(() -> service.enqueue(KEY, new PharmacyQueueEnqueueRequest(PRESCRIPTION_NO)),
                ErrorCode.UNAVAILABLE);
        verifyNoQueueWrites();
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    // ------------------------------------------------------------------ list

    @Test
    void listMapsRowsOrderedAsReturnedAndAcceptsOptionalState() {
        PharmacyQueue waiting = queue(11L, "CF-A", 1001L, 88L, 1, "WAITING",
                Instant.parse("2026-12-21T08:00:00Z"), null, null);
        PharmacyQueue calling = queue(12L, "CF-B", 1002L, 89L, 2, "CALLING",
                Instant.parse("2026-12-21T08:05:00Z"), Instant.parse("2026-12-21T08:20:00Z"), 41L);
        when(queueMapper.selectList(any())).thenReturn(List.of(waiting, calling));

        PharmacyQueueListResponse response = service.list(null);

        assertThat(response.items()).hasSize(2);
        assertThat(response.items().get(0).id()).isEqualTo("11");
        assertThat(response.items().get(0).queueState()).isEqualTo("WAITING");
        assertThat(response.items().get(1).id()).isEqualTo("12");
        assertThat(response.items().get(1).pharmacistId()).isEqualTo("41");
        assertThat(response.items().get(1).callTime()).isEqualTo(Instant.parse("2026-12-21T08:20:00Z"));
        assertThat(response.items().get(1).patientId()).isEqualTo("89");
        assertThat(response.items().get(1).registrationId()).isEqualTo("1002");

        assertThat(service.list("   ").items()).hasSize(2);
        assertThat(service.list("WAITING").items()).hasSize(2);
        assertThat(service.list("DONE").items()).hasSize(2);
    }

    @Test
    void listRejectsUnknownQueueState() {
        assertBiz(() -> service.list("UNKNOWN"), ErrorCode.INVALID);
        assertBiz(() -> service.list("waiting"), ErrorCode.INVALID);
        verifyNoInteractions(queueMapper);
    }

    // ------------------------------------------------------------------ call

    @Test
    void callPicksEarliestWaitingAndMarksCallingWithDoctorId() {
        when(qualificationService.requireOnDutyPharmacist("41")).thenReturn(41L);
        PharmacyQueue waiting = queue(11L, PRESCRIPTION_NO, 1001L, 88L, 1, "WAITING",
                Instant.parse("2026-12-21T08:00:00Z"), null, null);
        when(queueMapper.selectOne(any())).thenReturn(waiting);

        PharmacyQueueEntryView view = service.call("call-key-1", new PharmacyQueueCallRequest("41"));

        assertThat(view.id()).isEqualTo("11");
        assertThat(view.queueState()).isEqualTo("CALLING");
        assertThat(view.pharmacistId()).isEqualTo("41");
        assertThat(view.callTime()).isNotNull();
        assertThat(view.updatedAt()).isEqualTo(view.callTime());
        assertThat(view.finishTime()).isNull();

        ArgumentCaptor<PharmacyQueue> captor = ArgumentCaptor.forClass(PharmacyQueue.class);
        verify(queueMapper).updateById(captor.capture());
        PharmacyQueue updated = captor.getValue();
        assertThat(updated.getId()).isEqualTo(11L);
        assertThat(updated.getQueueState()).isEqualTo("CALLING");
        assertThat(updated.getPharmacistId()).isEqualTo(41L);
        assertThat(updated.getCallTime()).isNotNull();

        ArgumentCaptor<IdempotencyRecord> recordCaptor = ArgumentCaptor.forClass(IdempotencyRecord.class);
        verify(recordMapper).insert(recordCaptor.capture());
        assertThat(recordCaptor.getValue().getCaller()).isEqualTo("41");
        assertThat(recordCaptor.getValue().getAction()).isEqualTo("LI-WS-07");
        assertThat(recordCaptor.getValue().getIdempotencyKey()).isEqualTo("call-key-1");
        assertThat(recordCaptor.getValue().getRequestHash())
                .isEqualTo(idempotencyService.hash(new PharmacyQueueService.CallFingerprint("41")));
    }

    @Test
    void callWithoutWaitingPrescriptionIsConflictAndWritesNothing() {
        when(qualificationService.requireOnDutyPharmacist("41")).thenReturn(41L);
        when(queueMapper.selectOne(any())).thenReturn(null);

        assertBiz(() -> service.call("call-key-2", new PharmacyQueueCallRequest("41")), ErrorCode.CONFLICT);
        verify(queueMapper, never()).updateById(any(PharmacyQueue.class));
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    @Test
    void callRejectsUnqualifiedPharmacistBeforeTouchingQueue() {
        when(qualificationService.requireOnDutyPharmacist("42"))
                .thenThrow(new BizException(ErrorCode.FORBIDDEN, "药师当前未在岗: 42"));

        assertBiz(() -> service.call("call-key-3", new PharmacyQueueCallRequest("42")), ErrorCode.FORBIDDEN);
        verifyNoInteractions(queueMapper);
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    @Test
    void callRejectsMissingOrMalformedDoctorIdOrKey() {
        for (String bad : new String[]{null, "", "   ", "abc", "0", "-5", "1.5", "9223372036854775808"}) {
            assertBiz(() -> service.call("k", new PharmacyQueueCallRequest(bad)), ErrorCode.INVALID);
        }
        assertBiz(() -> service.call("k", null), ErrorCode.INVALID);
        verifyNoInteractions(qualificationService, queueMapper, recordMapper);

        assertBiz(() -> service.call(null, new PharmacyQueueCallRequest("41")), ErrorCode.INVALID);
        assertBiz(() -> service.call("k".repeat(65), new PharmacyQueueCallRequest("41")), ErrorCode.INVALID);
        verifyNoInteractions(qualificationService, queueMapper, recordMapper);
    }

    @Test
    void callSameKeyReplaysStoredResultWithoutCallingNextPatient() throws Exception {
        PharmacyQueueEntryView stored = capturedView("11", PRESCRIPTION_NO, "CALLING", "41");
        IdempotencyRecord record = record("41", "LI-WS-07", "call-key-1",
                idempotencyService.hash(new PharmacyQueueService.CallFingerprint("41")), stored);
        when(recordMapper.selectOne(any())).thenReturn(record);

        PharmacyQueueEntryView replay = service.call("call-key-1", new PharmacyQueueCallRequest("41"));

        assertThat(replay).isEqualTo(stored);
        verifyNoInteractions(qualificationService, queueMapper);
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    // ------------------------------------------------------------------ helpers

    private void verifyNoQueueWrites() {
        verify(queueMapper, never()).insert(any(PharmacyQueue.class));
        verify(queueMapper, never()).updateById(any(PharmacyQueue.class));
        verify(queueMapper, never()).selectMaxQueueNumber();
    }

    private static PharmacyCheckInView checkedIn(String prescriptionNo) {
        PharmacyCheckInView view = new PharmacyCheckInView();
        view.setPrescriptionNo(prescriptionNo);
        view.setRegistrationId("1001");
        view.setCheckInStatus("CHECKED_IN");
        view.setCheckedInAt("2026-12-21T16:10:00+08:00");
        view.setPharmacyStatus("CHECKED_IN");
        return view;
    }

    private static PrescriptionView prescription(String prescriptionNo) {
        PrescriptionView view = new PrescriptionView();
        view.setPrescriptionId("7001");
        view.setPrescriptionNo(prescriptionNo);
        view.setRegistrationId("1001");
        view.setPatientId("88");
        view.setDoctorId("10");
        view.setDepartmentId("5");
        view.setPharmacyStatus("CHECKED_IN");
        return view;
    }

    private static PharmacyQueue queue(long id, String prescriptionNo, long registrationId, long patientId,
                                       int queueNumber, String state, Instant checkInTime, Instant callTime,
                                       Long pharmacistId) {
        PharmacyQueue queue = new PharmacyQueue();
        queue.setId(id);
        queue.setPrescriptionNo(prescriptionNo);
        queue.setRegistrationId(registrationId);
        queue.setPatientId(patientId);
        queue.setQueueNumber(queueNumber);
        queue.setQueueState(state);
        queue.setCheckInTime(checkInTime);
        queue.setCallTime(callTime);
        queue.setPharmacistId(pharmacistId);
        queue.setCreatedAt(checkInTime);
        queue.setUpdatedAt(callTime == null ? checkInTime : callTime);
        return queue;
    }

    private static PharmacyQueueEntryView view(String id, String prescriptionNo, int queueNumber, String state) {
        Instant checkIn = Instant.parse("2026-12-21T08:10:00Z");
        Instant call = "CALLING".equals(state) ? Instant.parse("2026-12-21T08:20:00Z") : null;
        return new PharmacyQueueEntryView(id, prescriptionNo, "1001", "88", queueNumber, state,
                checkIn, call, "CALLING".equals(state) ? "41" : null, null, checkIn, call == null ? checkIn : call);
    }

    private static PharmacyQueueEntryView capturedView(String id, String prescriptionNo, String state,
                                                       String pharmacistId) {
        Instant checkIn = Instant.parse("2026-12-21T08:10:00Z");
        Instant call = Instant.parse("2026-12-21T08:20:00Z");
        return new PharmacyQueueEntryView(id, prescriptionNo, "1001", "88", 1, state,
                checkIn, call, pharmacistId, null, checkIn, call);
    }

    private static IdempotencyRecord record(String caller, String action, String key, String hash, Object body)
            throws Exception {
        ObjectMapper mapper = JsonMapper.builder()
                .addModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .build();
        IdempotencyRecord record = new IdempotencyRecord();
        record.setId(1L);
        record.setCaller(caller);
        record.setAction(action);
        record.setIdempotencyKey(key);
        record.setRequestHash(hash);
        record.setResponseBody(mapper.writeValueAsString(body));
        record.setCreatedAt(Instant.parse("2026-12-21T08:20:00Z"));
        return record;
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
