package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.PaymentCloseRequest;
import com.carelink.li.dto.PaymentCloseResult;
import com.carelink.li.dto.PaymentOrderView;
import com.carelink.li.dto.PaymentRefundRequest;
import com.carelink.li.dto.PaymentRefundResult;
import com.carelink.li.dto.PharmacyDispenseRequest;
import com.carelink.li.dto.PharmacyDispenseResponse;
import com.carelink.li.dto.PharmacyStatusWriteback;
import com.carelink.li.dto.PharmacyStatusWriteback.ShortageDetail;
import com.carelink.li.dto.ref.PrescriptionItemView;
import com.carelink.li.dto.ref.PrescriptionView;
import com.carelink.li.entity.DrugInfo;
import com.carelink.li.entity.IdempotencyRecord;
import com.carelink.li.entity.PharmacyDispense;
import com.carelink.li.entity.PharmacyDispenseItem;
import com.carelink.li.entity.PharmacyQueue;
import com.carelink.li.entity.PharmacyReview;
import com.carelink.li.mapper.DrugInfoMapper;
import com.carelink.li.mapper.IdempotencyRecordMapper;
import com.carelink.li.mapper.PharmacyDispenseItemMapper;
import com.carelink.li.mapper.PharmacyDispenseMapper;
import com.carelink.li.mapper.PharmacyQueueMapper;
import com.carelink.li.mapper.PharmacyReviewMapper;
import com.carelink.li.port.PaymentPort;
import com.carelink.li.port.PrescriptionQueryPort;
import com.carelink.li.port.PrescriptionWritebackPort;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PharmacyDispenseServiceTest {

    private static final String NO = "CF20261221001";
    private static final String PAY_NO = "PAY1";
    private static final String KEY = "dispense-key-1";
    private static final Instant T0 = Instant.parse("2026-12-21T08:30:00Z");

    @Mock
    private PrescriptionQueryPort prescriptionPort;
    @Mock
    private PrescriptionWritebackPort writebackPort;
    @Mock
    private PaymentPort paymentPort;
    @Mock
    private PharmacistQualificationService qualificationService;
    @Mock
    private DrugInfoMapper drugInfoMapper;
    @Mock
    private PharmacyReviewMapper reviewMapper;
    @Mock
    private PharmacyDispenseMapper dispenseMapper;
    @Mock
    private PharmacyDispenseItemMapper dispenseItemMapper;
    @Mock
    private PharmacyQueueMapper queueMapper;
    @Mock
    private IdempotencyRecordMapper recordMapper;

    private IdempotencyService idempotencyService;
    private PharmacyDispenseService service;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = JsonMapper.builder()
                .addModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .build();
        idempotencyService = new IdempotencyService(recordMapper, objectMapper);
        service = new PharmacyDispenseService(prescriptionPort, writebackPort, paymentPort, qualificationService,
                idempotencyService, drugInfoMapper, reviewMapper, dispenseMapper, dispenseItemMapper, queueMapper);
    }

    // ------------------------------------------------------------------ happy path

    @Test
    void dispenseSuccessDeductsStockWritesRecordsWaitPayReceiptAndMarksQueueDone() {
        when(qualificationService.requireOnDutyPharmacist("41")).thenReturn(41L);
        when(prescriptionPort.getPrescription(NO)).thenReturn(rx("WAIT_PAY", "52.10"));
        when(queueMapper.selectOne(any())).thenReturn(queue("CALLING"));
        when(reviewMapper.selectOne(any())).thenReturn(passedReview());
        when(paymentPort.getOrder(PAY_NO)).thenReturn(paid("52.10"));
        DrugInfo drug5 = drug(5L, "阿莫西林胶囊", "120.000", true);
        DrugInfo drug7 = drug(7L, "布洛芬缓释胶囊", "8.000", true);
        when(drugInfoMapper.selectList(any())).thenReturn(new ArrayList<DrugInfo>(List.of(drug5, drug7)));

        PharmacyDispenseResponse response = service.dispense(KEY, new PharmacyDispenseRequest(NO, PAY_NO, "41"));

        assertThat(response.prescriptionNo()).isEqualTo(NO);
        assertThat(response.pharmacyStatus()).isEqualTo("DISPENSED");
        assertThat(response.payStatus()).isEqualTo("PAID");
        assertThat(response.payOrderNo()).isEqualTo(PAY_NO);
        assertThat(response.pharmacistId()).isEqualTo("41");
        assertThat(response.dispensedAt()).isNotNull();
        assertThat(response.returnReason()).isNull();
        assertThat(response.refundNo()).isNull();
        assertThat(response.shortages()).isEmpty();
        assertThat(response.items()).hasSize(2);
        assertThat(response.items().get(0).prescriptionItemId()).isEqualTo("701");
        assertThat(response.items().get(0).drugId()).isEqualTo("5");
        assertThat(response.items().get(0).drugName()).isEqualTo("阿莫西林胶囊");
        assertThat(response.items().get(0).quantity()).isEqualByComparingTo("1");
        assertThat(response.items().get(0).stockBefore()).isEqualByComparingTo("120.000");
        assertThat(response.items().get(0).stockAfter()).isEqualByComparingTo("119.000");
        assertThat(response.items().get(1).prescriptionItemId()).isEqualTo("702");
        assertThat(response.items().get(1).drugId()).isEqualTo("7");
        assertThat(response.items().get(1).quantity()).isEqualByComparingTo("2");
        assertThat(response.items().get(1).stockBefore()).isEqualByComparingTo("8.000");
        assertThat(response.items().get(1).stockAfter()).isEqualByComparingTo("6.000");

        assertThat(drug5.getStockQuantity()).isEqualByComparingTo("119.000");
        assertThat(drug7.getStockQuantity()).isEqualByComparingTo("6.000");
        assertThat(drug5.getUpdatedAt()).isNotNull();
        verify(drugInfoMapper, times(2)).updateById(any(DrugInfo.class));

        ArgumentCaptor<PharmacyDispense> dispenseCaptor = ArgumentCaptor.forClass(PharmacyDispense.class);
        verify(dispenseMapper).insert(dispenseCaptor.capture());
        PharmacyDispense dispense = dispenseCaptor.getValue();
        assertThat(dispense.getPrescriptionNo()).isEqualTo(NO);
        assertThat(dispense.getRegistrationId()).isEqualTo(1001L);
        assertThat(dispense.getPatientId()).isEqualTo(88L);
        assertThat(dispense.getPayOrderNo()).isEqualTo(PAY_NO);
        assertThat(dispense.getPayStatus()).isEqualTo("PAID");
        assertThat(dispense.getPharmacistId()).isEqualTo(41L);
        assertThat(dispense.getDispensedAt()).isNotNull();
        assertThat(dispense.getStockDeducted()).isTrue();
        assertThat(dispense.getCreatedAt()).isNotNull();

        ArgumentCaptor<PharmacyDispenseItem> itemCaptor = ArgumentCaptor.forClass(PharmacyDispenseItem.class);
        verify(dispenseItemMapper, times(2)).insert(itemCaptor.capture());
        List<PharmacyDispenseItem> items = itemCaptor.getAllValues();
        assertThat(items.get(0).getPrescriptionNo()).isEqualTo(NO);
        assertThat(items.get(0).getPrescriptionItemId()).isEqualTo(701L);
        assertThat(items.get(0).getDrugId()).isEqualTo(5L);
        assertThat(items.get(0).getDrugName()).isEqualTo("阿莫西林胶囊");
        assertThat(items.get(0).getQuantity()).isEqualByComparingTo("1");
        assertThat(items.get(0).getStockBefore()).isEqualByComparingTo("120.000");
        assertThat(items.get(0).getStockAfter()).isEqualByComparingTo("119.000");
        assertThat(items.get(1).getPrescriptionItemId()).isEqualTo(702L);
        assertThat(items.get(1).getDrugId()).isEqualTo(7L);
        assertThat(items.get(1).getQuantity()).isEqualByComparingTo("2");
        assertThat(items.get(1).getStockBefore()).isEqualByComparingTo("8.000");
        assertThat(items.get(1).getStockAfter()).isEqualByComparingTo("6.000");

        ArgumentCaptor<PharmacyStatusWriteback> writebackCaptor = ArgumentCaptor.forClass(PharmacyStatusWriteback.class);
        verify(writebackPort).writePharmacyStatus(eq(NO), writebackCaptor.capture(), eq(KEY));
        PharmacyStatusWriteback writeback = writebackCaptor.getValue();
        assertThat(writeback.pharmacyStatus()).isEqualTo("DISPENSED");
        assertThat(writeback.payOrderNo()).isEqualTo(PAY_NO);
        assertThat(writeback.payStatus()).isEqualTo("PAID");
        assertThat(writeback.pharmacistId()).isEqualTo("41");
        assertThat(writeback.reviewResult()).isEqualTo("PASS");
        assertThat(writeback.reviewRemark()).isEqualTo("同意发药");
        assertThat(writeback.dispensedAt()).isEqualTo(response.dispensedAt());
        assertThat(writeback.transactionNo()).isEqualTo("TXN1");
        assertThat(writeback.returnReason()).isNull();
        assertThat(writeback.refundNo()).isNull();
        assertThat(writeback.shortages()).isNull();
        assertThat(writeback.checkInTime()).isEqualTo(queue("CALLING").getCheckInTime());

        ArgumentCaptor<PharmacyQueue> queueCaptor = ArgumentCaptor.forClass(PharmacyQueue.class);
        verify(queueMapper).updateById(queueCaptor.capture());
        assertThat(queueCaptor.getValue().getQueueState()).isEqualTo("DONE");
        assertThat(queueCaptor.getValue().getFinishTime()).isNotNull();

        ArgumentCaptor<IdempotencyRecord> recordCaptor = ArgumentCaptor.forClass(IdempotencyRecord.class);
        verify(recordMapper).insert(recordCaptor.capture());
        assertThat(recordCaptor.getValue().getCaller()).isEqualTo("41");
        assertThat(recordCaptor.getValue().getAction()).isEqualTo("LI-WS-11");
        assertThat(recordCaptor.getValue().getRequestHash())
                .isEqualTo(idempotencyService.hash(new PharmacyDispenseService.DispenseFingerprint(NO, PAY_NO, "41")));
    }

    @Test
    void dispenseAggregatesDuplicateDrugLinesAndTracksRunningStockBeforeAfter() {
        when(qualificationService.requireOnDutyPharmacist("41")).thenReturn(41L);
        PrescriptionView rx = rx("WAIT_PAY", "2220.00");
        rx.setItems(new ArrayList<PrescriptionItemView>(List.of(
                item("801", "5", "阿莫西林胶囊", "每次2粒", "60", "18.50"),
                item("802", "5", "阿莫西林胶囊", "每次2粒", "60", "18.50"))));
        when(prescriptionPort.getPrescription(NO)).thenReturn(rx);
        when(reviewMapper.selectOne(any())).thenReturn(passedReview());
        when(paymentPort.getOrder(PAY_NO)).thenReturn(paid("2220.00"));
        DrugInfo drug5 = drug(5L, "阿莫西林胶囊", "120.000", true);
        when(drugInfoMapper.selectList(any())).thenReturn(new ArrayList<DrugInfo>(List.of(drug5)));

        PharmacyDispenseResponse response = service.dispense(KEY, new PharmacyDispenseRequest(NO, PAY_NO, "41"));

        assertThat(response.pharmacyStatus()).isEqualTo("DISPENSED");
        assertThat(response.items()).hasSize(2);
        assertThat(response.items().get(0).stockBefore()).isEqualByComparingTo("120.000");
        assertThat(response.items().get(0).stockAfter()).isEqualByComparingTo("60");
        assertThat(response.items().get(1).stockBefore()).isEqualByComparingTo("60");
        assertThat(response.items().get(1).stockAfter()).isEqualByComparingTo("0");
        assertThat(drug5.getStockQuantity()).isEqualByComparingTo("0");
    }

    // ------------------------------------------------------------------ idempotency / existing record

    @Test
    void dispenseSameIdempotencyKeyReplaysStoredResponse() throws Exception {
        PharmacyDispenseResponse stored = new PharmacyDispenseResponse(NO, "DISPENSED", "PAID", PAY_NO, "9",
                T0, "41", List.of(), List.of(), null, null);
        when(recordMapper.selectOne(any())).thenReturn(record("41", "LI-WS-11", KEY,
                idempotencyService.hash(new PharmacyDispenseService.DispenseFingerprint(NO, PAY_NO, "41")), stored));

        PharmacyDispenseResponse replay = service.dispense(KEY, new PharmacyDispenseRequest(NO, PAY_NO, "41"));

        assertThat(replay).isEqualTo(stored);
        verifyNoInteractions(qualificationService, prescriptionPort, writebackPort, paymentPort, drugInfoMapper,
                reviewMapper, dispenseMapper, dispenseItemMapper, queueMapper);
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    @Test
    void dispenseExistingLocalRecordOnlyReWritebacksWhenShenNotYetDispensed() {
        when(qualificationService.requireOnDutyPharmacist("41")).thenReturn(41L);
        when(prescriptionPort.getPrescription(NO)).thenReturn(rx("WAIT_PAY", "52.10"));
        when(queueMapper.selectOne(any())).thenReturn(queue("CALLING"));
        PharmacyDispense existing = existingDispense();
        when(dispenseMapper.selectOne(any())).thenReturn(existing);
        when(dispenseItemMapper.selectList(any())).thenReturn(List.of(
                dispenseItem(701L, 5L, "阿莫西林胶囊", "1", "120.000", "119.000"),
                dispenseItem(702L, 7L, "布洛芬缓释胶囊", "2", "8.000", "6.000")));

        PharmacyDispenseResponse response = service.dispense("key-existing",
                new PharmacyDispenseRequest(NO, PAY_NO, "41"));

        assertThat(response.dispenseId()).isEqualTo("99");
        assertThat(response.pharmacyStatus()).isEqualTo("DISPENSED");
        assertThat(response.dispensedAt()).isEqualTo(T0);
        assertThat(response.items()).hasSize(2);
        assertThat(response.items().get(0).stockBefore()).isEqualByComparingTo("120.000");
        assertThat(response.items().get(0).stockAfter()).isEqualByComparingTo("119.000");

        ArgumentCaptor<PharmacyStatusWriteback> captor = ArgumentCaptor.forClass(PharmacyStatusWriteback.class);
        verify(writebackPort).writePharmacyStatus(eq(NO), captor.capture(), eq("key-existing"));
        assertThat(captor.getValue().pharmacyStatus()).isEqualTo("DISPENSED");
        assertThat(captor.getValue().dispensedAt()).isEqualTo(T0);
        assertThat(captor.getValue().payOrderNo()).isEqualTo(PAY_NO);
        assertThat(captor.getValue().pharmacistId()).isEqualTo("41");
        assertThat(captor.getValue().transactionNo()).isNull();

        verifyNoInteractions(paymentPort, reviewMapper, drugInfoMapper);
        verify(dispenseMapper, never()).insert(any(PharmacyDispense.class));
        verify(dispenseItemMapper, never()).insert(any(PharmacyDispenseItem.class));
        verify(drugInfoMapper, never()).updateById(any(DrugInfo.class));
        verify(queueMapper).updateById(any(PharmacyQueue.class));
    }

    @Test
    void dispenseExistingLocalRecordAndAlreadyDispensedInShenSkipsWriteback() {
        when(qualificationService.requireOnDutyPharmacist("41")).thenReturn(41L);
        when(prescriptionPort.getPrescription(NO)).thenReturn(rx("DISPENSED", "52.10"));
        when(dispenseMapper.selectOne(any())).thenReturn(existingDispense());
        when(dispenseItemMapper.selectList(any())).thenReturn(List.of(
                dispenseItem(701L, 5L, "阿莫西林胶囊", "1", "120.000", "119.000")));

        PharmacyDispenseResponse response = service.dispense("key-existing-2",
                new PharmacyDispenseRequest(NO, PAY_NO, "41"));

        assertThat(response.pharmacyStatus()).isEqualTo("DISPENSED");
        assertThat(response.dispenseId()).isEqualTo("99");
        verifyNoInteractions(writebackPort, paymentPort, reviewMapper, drugInfoMapper);
        verify(dispenseMapper, never()).insert(any(PharmacyDispense.class));
        verify(drugInfoMapper, never()).updateById(any(DrugInfo.class));
    }

    // ------------------------------------------------------------------ gates

    @Test
    void dispenseUnpaidWithEnoughStockIsRejectedAndChangesNothing() {
        baselineStubs("52.10");
        when(paymentPort.getOrder(PAY_NO)).thenReturn(payment("PENDING_PAYMENT", "52.10", null, "0.00"));
        when(drugInfoMapper.selectList(any())).thenReturn(new ArrayList<DrugInfo>(List.of(
                drug(5L, "阿莫西林胶囊", "120.000", true), drug(7L, "布洛芬缓释胶囊", "8.000", true))));

        assertBiz(() -> service.dispense(KEY, new PharmacyDispenseRequest(NO, PAY_NO, "41")), ErrorCode.CONFLICT);

        verifyNoInteractions(writebackPort);
        verify(dispenseMapper, never()).insert(any(PharmacyDispense.class));
        verify(dispenseItemMapper, never()).insert(any(PharmacyDispenseItem.class));
        verify(drugInfoMapper, never()).updateById(any(DrugInfo.class));
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    @Test
    void dispenseRequiresPassReviewAndWaitPayState() {
        when(qualificationService.requireOnDutyPharmacist("41")).thenReturn(41L);

        when(prescriptionPort.getPrescription(NO)).thenReturn(rx("WAIT_PAY", "52.10"));
        when(reviewMapper.selectOne(any())).thenReturn(null);
        assertBiz(() -> service.dispense("k1", new PharmacyDispenseRequest(NO, PAY_NO, "41")), ErrorCode.CONFLICT);

        PharmacyReview rejected = passedReview();
        rejected.setFinalDecision("REJECT");
        when(reviewMapper.selectOne(any())).thenReturn(rejected);
        assertBiz(() -> service.dispense("k2", new PharmacyDispenseRequest(NO, PAY_NO, "41")), ErrorCode.CONFLICT);

        when(reviewMapper.selectOne(any())).thenReturn(passedReview());
        when(prescriptionPort.getPrescription(NO)).thenReturn(rx("REVIEWED", "52.10"));
        assertBiz(() -> service.dispense("k3", new PharmacyDispenseRequest(NO, PAY_NO, "41")), ErrorCode.CONFLICT);

        PrescriptionView otherPayNo = rx("WAIT_PAY", "52.10");
        otherPayNo.setPayOrderNo("PAY-OTHER");
        when(prescriptionPort.getPrescription(NO)).thenReturn(otherPayNo);
        assertBiz(() -> service.dispense("k4", new PharmacyDispenseRequest(NO, PAY_NO, "41")), ErrorCode.CONFLICT);

        verifyNoInteractions(paymentPort, drugInfoMapper, writebackPort);
        verify(dispenseMapper, never()).insert(any(PharmacyDispense.class));
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    @Test
    void dispenseQualificationFailureIsForbiddenBeforeReadingPrescription() {
        when(qualificationService.requireOnDutyPharmacist("42"))
                .thenThrow(new BizException(ErrorCode.FORBIDDEN, "药师当前未在岗: 42"));

        assertBiz(() -> service.dispense(KEY, new PharmacyDispenseRequest(NO, PAY_NO, "42")), ErrorCode.FORBIDDEN);
        verifyNoInteractions(prescriptionPort, paymentPort, drugInfoMapper, reviewMapper, dispenseMapper,
                dispenseItemMapper, queueMapper, writebackPort);
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    @Test
    void dispenseRejectsPaymentVerificationFailures() {
        baselineStubs("52.10");

        when(paymentPort.getOrder(PAY_NO)).thenReturn(null);
        assertBiz(() -> service.dispense("k-null", new PharmacyDispenseRequest(NO, PAY_NO, "41")), ErrorCode.NOT_FOUND);

        when(paymentPort.getOrder(PAY_NO)).thenReturn(new PaymentOrderView(PAY_NO, "EXAM_ORDER", NO, "88",
                new BigDecimal("52.10"), new BigDecimal("52.10"), BigDecimal.ZERO, "PAID", T0, "TXN1", null));
        assertBiz(() -> service.dispense("k-biz", new PharmacyDispenseRequest(NO, PAY_NO, "41")), ErrorCode.CONFLICT);

        when(paymentPort.getOrder(PAY_NO)).thenReturn(new PaymentOrderView(PAY_NO, "PRESCRIPTION", "OTHER", "88",
                new BigDecimal("52.10"), new BigDecimal("52.10"), BigDecimal.ZERO, "PAID", T0, "TXN1", null));
        assertBiz(() -> service.dispense("k-order", new PharmacyDispenseRequest(NO, PAY_NO, "41")), ErrorCode.CONFLICT);

        when(paymentPort.getOrder(PAY_NO)).thenReturn(new PaymentOrderView(PAY_NO, "PRESCRIPTION", NO, "999",
                new BigDecimal("52.10"), new BigDecimal("52.10"), BigDecimal.ZERO, "PAID", T0, "TXN1", null));
        assertBiz(() -> service.dispense("k-patient", new PharmacyDispenseRequest(NO, PAY_NO, "41")), ErrorCode.CONFLICT);

        when(paymentPort.getOrder(PAY_NO)).thenReturn(new PaymentOrderView(PAY_NO, "PRESCRIPTION", NO, "88",
                new BigDecimal("99.00"), new BigDecimal("99.00"), BigDecimal.ZERO, "PAID", T0, "TXN1", null));
        assertBiz(() -> service.dispense("k-amount", new PharmacyDispenseRequest(NO, PAY_NO, "41")), ErrorCode.CONFLICT);

        when(paymentPort.getOrder(PAY_NO)).thenReturn(payment("PAID", "52.10", "50.00", "0.00"));
        assertBiz(() -> service.dispense("k-underpaid", new PharmacyDispenseRequest(NO, PAY_NO, "41")), ErrorCode.CONFLICT);

        when(paymentPort.getOrder(PAY_NO)).thenReturn(payment("PAID", "52.10", "52.10", "1.00"));
        assertBiz(() -> service.dispense("k-refunded", new PharmacyDispenseRequest(NO, PAY_NO, "41")), ErrorCode.CONFLICT);

        when(paymentPort.getOrder(PAY_NO)).thenReturn(payment("CLOSED", "52.10", null, "0.00"));
        assertBiz(() -> service.dispense("k-closed", new PharmacyDispenseRequest(NO, PAY_NO, "41")), ErrorCode.CONFLICT);

        verifyNoInteractions(drugInfoMapper, writebackPort);
        verify(dispenseMapper, never()).insert(any(PharmacyDispense.class));
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    @Test
    void dispenseValidatesKeyPrescriptionNoPayOrderNoAndPharmacist() {
        assertBiz(() -> service.dispense(null, new PharmacyDispenseRequest(NO, PAY_NO, "41")), ErrorCode.INVALID);
        assertBiz(() -> service.dispense(" ", new PharmacyDispenseRequest(NO, PAY_NO, "41")), ErrorCode.INVALID);
        assertBiz(() -> service.dispense("k".repeat(65), new PharmacyDispenseRequest(NO, PAY_NO, "41")),
                ErrorCode.INVALID);
        assertBiz(() -> service.dispense(KEY, null), ErrorCode.INVALID);
        assertBiz(() -> service.dispense(KEY, new PharmacyDispenseRequest(" ", PAY_NO, "41")), ErrorCode.INVALID);
        assertBiz(() -> service.dispense(KEY, new PharmacyDispenseRequest(NO, " ", "41")), ErrorCode.INVALID);
        assertBiz(() -> service.dispense(KEY, new PharmacyDispenseRequest(NO, "P".repeat(33), "41")),
                ErrorCode.INVALID);
        assertBiz(() -> service.dispense(KEY, new PharmacyDispenseRequest(NO, PAY_NO, null)), ErrorCode.INVALID);
        assertBiz(() -> service.dispense(KEY, new PharmacyDispenseRequest(NO, PAY_NO, "abc")), ErrorCode.INVALID);
        verifyNoInteractions(qualificationService, prescriptionPort, writebackPort, paymentPort, drugInfoMapper,
                reviewMapper, dispenseMapper, dispenseItemMapper, queueMapper, recordMapper);
    }

    // ------------------------------------------------------------------ shortage: paid -> PAY-C03

    @Test
    void dispensePaidShortageWritesReturnedThenRefundsThenRefundedWithoutDeduction() {
        baselineStubs("186.50");
        when(prescriptionPort.getPrescription(NO)).thenReturn(rxWithQuantity("WAIT_PAY", "186.50", "10"));
        when(paymentPort.getOrder(PAY_NO)).thenReturn(paid("186.50"));
        DrugInfo drug5 = drug(5L, "阿莫西林胶囊", "120.000", true);
        DrugInfo drug7 = drug(7L, "布洛芬缓释胶囊", "8.000", true);
        when(drugInfoMapper.selectList(any())).thenReturn(new ArrayList<DrugInfo>(List.of(drug5, drug7)));
        when(paymentPort.refund(any(PaymentRefundRequest.class), eq(KEY)))
                .thenReturn(new PaymentRefundResult("RF1", PAY_NO, new BigDecimal("186.50"), T0, "SUCCESS"));

        PharmacyDispenseResponse response = service.dispense(KEY, new PharmacyDispenseRequest(NO, PAY_NO, "41"));

        assertThat(response.pharmacyStatus()).isEqualTo("RETURNED");
        assertThat(response.payStatus()).isEqualTo("REFUNDED");
        assertThat(response.payOrderNo()).isEqualTo(PAY_NO);
        assertThat(response.dispenseId()).isNull();
        assertThat(response.refundNo()).isEqualTo("RF1");
        assertThat(response.items()).isEmpty();
        assertThat(response.returnReason()).contains("布洛芬缓释胶囊");
        assertThat(response.shortages()).hasSize(1);
        ShortageDetail shortage = response.shortages().get(0);
        assertThat(shortage.prescriptionItemId()).isEqualTo("702");
        assertThat(shortage.drugId()).isEqualTo("7");
        assertThat(shortage.requiredQuantity()).isEqualByComparingTo("10");
        assertThat(shortage.stockQuantity()).isEqualByComparingTo("8.000");

        ArgumentCaptor<PaymentRefundRequest> refundCaptor = ArgumentCaptor.forClass(PaymentRefundRequest.class);
        verify(paymentPort).refund(refundCaptor.capture(), eq(KEY));
        assertThat(refundCaptor.getValue().payOrderNo()).isEqualTo(PAY_NO);
        assertThat(refundCaptor.getValue().bizType()).isEqualTo("PRESCRIPTION");
        assertThat(refundCaptor.getValue().bizOrderNo()).isEqualTo(NO);
        assertThat(refundCaptor.getValue().reasonCode()).isEqualTo("OUT_OF_STOCK");
        assertThat(refundCaptor.getValue().reason()).isEqualTo(response.returnReason());

        ArgumentCaptor<PharmacyStatusWriteback> wbCaptor = ArgumentCaptor.forClass(PharmacyStatusWriteback.class);
        verify(writebackPort, times(2)).writePharmacyStatus(eq(NO), wbCaptor.capture(), eq(KEY));
        List<PharmacyStatusWriteback> writebacks = wbCaptor.getAllValues();
        assertThat(writebacks.get(0).pharmacyStatus()).isEqualTo("RETURNED");
        assertThat(writebacks.get(0).payStatus()).isEqualTo("PAID");
        assertThat(writebacks.get(0).returnReason()).isEqualTo(response.returnReason());
        assertThat(writebacks.get(0).shortages()).isEqualTo(response.shortages());
        assertThat(writebacks.get(0).refundNo()).isNull();
        assertThat(writebacks.get(0).pharmacistId()).isEqualTo("41");
        assertThat(writebacks.get(1).pharmacyStatus()).isEqualTo("REFUNDED");
        assertThat(writebacks.get(1).payStatus()).isEqualTo("REFUNDED");
        assertThat(writebacks.get(1).refundNo()).isEqualTo("RF1");
        assertThat(writebacks.get(1).returnReason()).isEqualTo(response.returnReason());

        verify(dispenseMapper, never()).insert(any(PharmacyDispense.class));
        verify(dispenseItemMapper, never()).insert(any(PharmacyDispenseItem.class));
        verify(drugInfoMapper, never()).updateById(any(DrugInfo.class));
        assertThat(drug5.getStockQuantity()).isEqualByComparingTo("120.000");
        assertThat(drug7.getStockQuantity()).isEqualByComparingTo("8.000");
        verify(queueMapper).updateById(any(PharmacyQueue.class));
        verify(recordMapper).insert(any(IdempotencyRecord.class));
    }

    @Test
    void dispensePaidShortageRefundFailureDoesNotWriteRefundedOrStoreRecord() {
        baselineStubs("186.50");
        when(prescriptionPort.getPrescription(NO)).thenReturn(rxWithQuantity("WAIT_PAY", "186.50", "10"));
        when(paymentPort.getOrder(PAY_NO)).thenReturn(paid("186.50"));
        when(drugInfoMapper.selectList(any())).thenReturn(new ArrayList<DrugInfo>(List.of(
                drug(5L, "阿莫西林胶囊", "120.000", true), drug(7L, "布洛芬缓释胶囊", "8.000", true))));
        when(paymentPort.refund(any(PaymentRefundRequest.class), eq(KEY)))
                .thenThrow(new BizException(ErrorCode.UNAVAILABLE, "余组 PAY-C03 退款超时"));

        assertBiz(() -> service.dispense(KEY, new PharmacyDispenseRequest(NO, PAY_NO, "41")), ErrorCode.UNAVAILABLE);

        ArgumentCaptor<PharmacyStatusWriteback> wbCaptor = ArgumentCaptor.forClass(PharmacyStatusWriteback.class);
        verify(writebackPort, times(1)).writePharmacyStatus(eq(NO), wbCaptor.capture(), eq(KEY));
        assertThat(wbCaptor.getValue().pharmacyStatus()).isEqualTo("RETURNED");
        verify(dispenseMapper, never()).insert(any(PharmacyDispense.class));
        verify(drugInfoMapper, never()).updateById(any(DrugInfo.class));
        verify(queueMapper, never()).updateById(any(PharmacyQueue.class));
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    // ------------------------------------------------------------------ shortage: unpaid -> PAY-C04

    @Test
    void dispenseUnpaidShortageWritesReturnedThenClosesAndWritesClosed() {
        baselineStubs("186.50");
        when(prescriptionPort.getPrescription(NO)).thenReturn(rxWithQuantity("WAIT_PAY", "186.50", "10"));
        when(paymentPort.getOrder(PAY_NO)).thenReturn(payment("PENDING_PAYMENT", "186.50", null, null));
        DrugInfo drug5 = drug(5L, "阿莫西林胶囊", "120.000", true);
        DrugInfo drug7 = drug(7L, "布洛芬缓释胶囊", "8.000", true);
        when(drugInfoMapper.selectList(any())).thenReturn(new ArrayList<DrugInfo>(List.of(drug5, drug7)));
        when(paymentPort.closeOrder(any(PaymentCloseRequest.class), eq(KEY)))
                .thenReturn(new PaymentCloseResult(PAY_NO, "CLOSED", T0));

        PharmacyDispenseResponse response = service.dispense(KEY, new PharmacyDispenseRequest(NO, PAY_NO, "41"));

        assertThat(response.pharmacyStatus()).isEqualTo("RETURNED");
        assertThat(response.payStatus()).isEqualTo("CLOSED");
        assertThat(response.refundNo()).isNull();
        assertThat(response.returnReason()).contains("布洛芬缓释胶囊");
        assertThat(response.shortages()).hasSize(1);
        assertThat(response.shortages().get(0).requiredQuantity()).isEqualByComparingTo("10");

        ArgumentCaptor<PaymentCloseRequest> closeCaptor = ArgumentCaptor.forClass(PaymentCloseRequest.class);
        verify(paymentPort).closeOrder(closeCaptor.capture(), eq(KEY));
        assertThat(closeCaptor.getValue().bizType()).isEqualTo("PRESCRIPTION");
        assertThat(closeCaptor.getValue().bizOrderNo()).isEqualTo(NO);
        assertThat(closeCaptor.getValue().reasonCode()).isEqualTo("OUT_OF_STOCK");
        verify(paymentPort, never()).refund(any(PaymentRefundRequest.class), any());

        ArgumentCaptor<PharmacyStatusWriteback> wbCaptor = ArgumentCaptor.forClass(PharmacyStatusWriteback.class);
        verify(writebackPort, times(2)).writePharmacyStatus(eq(NO), wbCaptor.capture(), eq(KEY));
        assertThat(wbCaptor.getAllValues().get(0).pharmacyStatus()).isEqualTo("RETURNED");
        assertThat(wbCaptor.getAllValues().get(0).payStatus()).isEqualTo("PENDING_PAYMENT");
        assertThat(wbCaptor.getAllValues().get(1).pharmacyStatus()).isEqualTo("CLOSED");
        assertThat(wbCaptor.getAllValues().get(1).payStatus()).isEqualTo("CLOSED");
        assertThat(wbCaptor.getAllValues().get(1).payOrderNo()).isEqualTo(PAY_NO);

        verify(dispenseMapper, never()).insert(any(PharmacyDispense.class));
        verify(drugInfoMapper, never()).updateById(any(DrugInfo.class));
        verify(queueMapper).updateById(any(PharmacyQueue.class));
        verify(recordMapper).insert(any(IdempotencyRecord.class));
    }

    // ------------------------------------------------------------------ helpers

    /** 默认：在岗药师、PASS 审方、CALLING 队列；支付结果由各测试覆盖。 */
    private void baselineStubs(String total) {
        when(qualificationService.requireOnDutyPharmacist("41")).thenReturn(41L);
        when(prescriptionPort.getPrescription(NO)).thenReturn(rx("WAIT_PAY", total));
        when(reviewMapper.selectOne(any())).thenReturn(passedReview());
        when(queueMapper.selectOne(any())).thenReturn(queue("CALLING"));
    }

    private static PrescriptionView rx(String status, String totalAmount) {
        return rxWithQuantity(status, totalAmount, "2");
    }

    private static PrescriptionView rxWithQuantity(String status, String totalAmount, String ibuprofenQty) {
        PrescriptionView rx = new PrescriptionView();
        rx.setPrescriptionId("7001");
        rx.setPrescriptionNo(NO);
        rx.setRegistrationId("1001");
        rx.setPatientId("88");
        rx.setDoctorId("10");
        rx.setDepartmentId("5");
        rx.setPharmacyStatus(status);
        rx.setReviewResult("PASS");
        rx.setPayOrderNo(PAY_NO);
        rx.setPayStatus("PENDING_PAYMENT");
        rx.setVersion(3);
        List<PrescriptionItemView> items = new ArrayList<PrescriptionItemView>();
        items.add(item("701", "5", "阿莫西林胶囊", "每次1粒，每日3次", "1", "18.50"));
        items.add(item("702", "7", "布洛芬缓释胶囊", "按需服用", ibuprofenQty, "16.80"));
        rx.setItems(items);
        return rx;
    }

    private static PrescriptionItemView item(String id, String drugId, String name, String usage, String qty,
                                             String price) {
        PrescriptionItemView item = new PrescriptionItemView();
        item.setPrescriptionItemId(id);
        item.setDrugId(drugId);
        item.setDrugName(name);
        item.setDrugUsage(usage);
        item.setDrugNumber(new BigDecimal(qty));
        item.setDrugPrice(new BigDecimal(price));
        return item;
    }

    private static PharmacyReview passedReview() {
        PharmacyReview review = new PharmacyReview();
        review.setId(9L);
        review.setPrescriptionNo(NO);
        review.setRegistrationId(1001L);
        review.setPatientId(88L);
        review.setPharmacistId(41L);
        review.setAiSuggestion("PASS");
        review.setAiRemark("可考虑发药");
        review.setFinalDecision("PASS");
        review.setFinalRemark("同意发药");
        review.setReviewedAt(T0);
        return review;
    }

    private static PharmacyQueue queue(String state) {
        PharmacyQueue queue = new PharmacyQueue();
        queue.setId(11L);
        queue.setPrescriptionNo(NO);
        queue.setRegistrationId(1001L);
        queue.setPatientId(88L);
        queue.setQueueNumber(1);
        queue.setQueueState(state);
        queue.setCheckInTime(Instant.parse("2026-12-21T08:10:00Z"));
        queue.setCallTime(Instant.parse("2026-12-21T08:20:00Z"));
        queue.setPharmacistId(41L);
        return queue;
    }

    private static DrugInfo drug(long id, String name, String stock, boolean enabled) {
        DrugInfo drug = new DrugInfo();
        drug.setId(id);
        drug.setDrugName(name);
        drug.setDrugCode("CODE-" + id);
        drug.setDrugPrice(new BigDecimal("18.50"));
        drug.setStockQuantity(new BigDecimal(stock));
        drug.setEnabled(enabled);
        return drug;
    }

    private static PaymentOrderView paid(String total) {
        return payment("PAID", total, total, "0.00");
    }

    private static PaymentOrderView payment(String status, String amount, String paidAmount, String refundedAmount) {
        return new PaymentOrderView(PAY_NO, "PRESCRIPTION", NO, "88",
                amount == null ? null : new BigDecimal(amount),
                paidAmount == null ? null : new BigDecimal(paidAmount),
                refundedAmount == null ? null : new BigDecimal(refundedAmount),
                status, T0, "TXN1", null);
    }

    private static PharmacyDispense existingDispense() {
        PharmacyDispense dispense = new PharmacyDispense();
        dispense.setId(99L);
        dispense.setPrescriptionNo(NO);
        dispense.setRegistrationId(1001L);
        dispense.setPatientId(88L);
        dispense.setPayOrderNo(PAY_NO);
        dispense.setPayStatus("PAID");
        dispense.setPharmacistId(41L);
        dispense.setDispensedAt(T0);
        dispense.setStockDeducted(Boolean.TRUE);
        dispense.setCreatedAt(T0);
        dispense.setUpdatedAt(T0);
        return dispense;
    }

    private static PharmacyDispenseItem dispenseItem(long prescriptionItemId, long drugId, String drugName,
                                                     String quantity, String before, String after) {
        PharmacyDispenseItem item = new PharmacyDispenseItem();
        item.setId(prescriptionItemId + 1000);
        item.setDispenseId(99L);
        item.setPrescriptionNo(NO);
        item.setPrescriptionItemId(prescriptionItemId);
        item.setDrugId(drugId);
        item.setDrugName(drugName);
        item.setQuantity(new BigDecimal(quantity));
        item.setStockBefore(new BigDecimal(before));
        item.setStockAfter(new BigDecimal(after));
        item.setCreatedAt(T0);
        return item;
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
        record.setCreatedAt(T0);
        return record;
    }

    private static void assertBiz(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call).isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException biz = (BizException) e;
                    assertThat(biz.errorCode()).isEqualTo(expected);
                    assertThat(biz.httpStatus()).isEqualTo(expected.httpStatus());
                });
    }
}
