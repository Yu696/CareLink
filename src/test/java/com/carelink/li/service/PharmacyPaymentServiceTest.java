package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.PaymentCreateRequest;
import com.carelink.li.dto.PaymentCreateResult;
import com.carelink.li.dto.PaymentOrderView;
import com.carelink.li.dto.PharmacyPaymentRequest;
import com.carelink.li.dto.PharmacyPaymentResponse;
import com.carelink.li.dto.PharmacyStatusWriteback;
import com.carelink.li.dto.ShortageItem;
import com.carelink.li.dto.StockCheckRequest;
import com.carelink.li.dto.StockCheckResponse;
import com.carelink.li.dto.ref.PrescriptionItemView;
import com.carelink.li.dto.ref.PrescriptionView;
import com.carelink.li.entity.IdempotencyRecord;
import com.carelink.li.entity.PharmacyReview;
import com.carelink.li.mapper.IdempotencyRecordMapper;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PharmacyPaymentServiceTest {

    private static final String NO = "CF20261221001";
    private static final String KEY = "pay-key-1";
    private static final String TOTAL = "52.10";

    @Mock
    private PrescriptionQueryPort prescriptionPort;
    @Mock
    private PrescriptionWritebackPort writebackPort;
    @Mock
    private PaymentPort paymentPort;
    @Mock
    private DrugService drugService;
    @Mock
    private PharmacyReviewMapper reviewMapper;
    @Mock
    private IdempotencyRecordMapper recordMapper;

    private IdempotencyService idempotencyService;
    private PharmacyPaymentService service;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = JsonMapper.builder()
                .addModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .build();
        idempotencyService = new IdempotencyService(recordMapper, objectMapper);
        service = new PharmacyPaymentService(prescriptionPort, writebackPort, paymentPort, drugService,
                reviewMapper, idempotencyService);
    }

    @Test
    void createPaymentSuccessUsesPrescriptionSnapshotAndWritesWaitPay() {
        when(prescriptionPort.getPrescription(NO)).thenReturn(rx("REVIEWED"));
        when(reviewMapper.selectOne(any())).thenReturn(passedReview());
        when(drugService.checkStock(any(StockCheckRequest.class))).thenReturn(new StockCheckResponse(true, List.of()));
        when(paymentPort.createOrder(any(PaymentCreateRequest.class), eq(KEY)))
                .thenReturn(new PaymentCreateResult("PAY1", "PRESCRIPTION", NO, new BigDecimal(TOTAL),
                        "PENDING_PAYMENT"));

        PharmacyPaymentResponse response = service.createPayment(KEY, new PharmacyPaymentRequest(NO, "5001"));

        assertThat(response.prescriptionNo()).isEqualTo(NO);
        assertThat(response.payOrderNo()).isEqualTo("PAY1");
        assertThat(response.payStatus()).isEqualTo("PENDING_PAYMENT");

        ArgumentCaptor<PaymentCreateRequest> payCaptor = ArgumentCaptor.forClass(PaymentCreateRequest.class);
        verify(paymentPort).createOrder(payCaptor.capture(), eq(KEY));
        PaymentCreateRequest payRequest = payCaptor.getValue();
        assertThat(payRequest.bizType()).isEqualTo("PRESCRIPTION");
        assertThat(payRequest.bizOrderNo()).isEqualTo(NO);
        assertThat(payRequest.userId()).isEqualTo("5001");
        assertThat(payRequest.patientId()).isEqualTo("88");
        assertThat(payRequest.title()).isEqualTo("处方药费");
        assertThat(payRequest.amount()).isEqualByComparingTo(TOTAL);
        assertThat(payRequest.items()).hasSize(2);
        PaymentCreateRequest.Item first = payRequest.items().get(0);
        assertThat(first.sourceId()).isEqualTo("701");
        assertThat(first.itemType()).isEqualTo("DRUG_FEE");
        assertThat(first.itemName()).isEqualTo("阿莫西林胶囊");
        assertThat(first.unitPrice()).isEqualByComparingTo("18.50");
        assertThat(first.quantity()).isEqualByComparingTo("1");
        assertThat(first.amount()).isEqualByComparingTo("18.50");
        PaymentCreateRequest.Item second = payRequest.items().get(1);
        assertThat(second.sourceId()).isEqualTo("702");
        assertThat(second.itemType()).isEqualTo("DRUG_FEE");
        assertThat(second.quantity()).isEqualByComparingTo("2");
        assertThat(second.unitPrice()).isEqualByComparingTo("16.80");
        assertThat(second.amount()).isEqualByComparingTo("33.60");

        ArgumentCaptor<StockCheckRequest> stockCaptor = ArgumentCaptor.forClass(StockCheckRequest.class);
        verify(drugService).checkStock(stockCaptor.capture());
        assertThat(stockCaptor.getValue().items()).hasSize(2);
        assertThat(stockCaptor.getValue().items().get(0).drugId()).isEqualTo("5");
        assertThat(stockCaptor.getValue().items().get(1).drugNumber()).isEqualByComparingTo("2");

        ArgumentCaptor<PharmacyStatusWriteback> writebackCaptor = ArgumentCaptor.forClass(PharmacyStatusWriteback.class);
        verify(writebackPort).writePharmacyStatus(eq(NO), writebackCaptor.capture(), eq(KEY));
        PharmacyStatusWriteback writeback = writebackCaptor.getValue();
        assertThat(writeback.pharmacyStatus()).isEqualTo("WAIT_PAY");
        assertThat(writeback.payOrderNo()).isEqualTo("PAY1");
        assertThat(writeback.payStatus()).isEqualTo("PENDING_PAYMENT");
        assertThat(writeback.payerUserId()).isEqualTo("5001");
        assertThat(writeback.pharmacistId()).isEqualTo("41");
        assertThat(writeback.reviewResult()).isEqualTo("PASS");
        assertThat(writeback.reviewRemark()).isEqualTo("同意发药");
        assertThat(writeback.returnReason()).isNull();
        assertThat(writeback.dispensedAt()).isNull();
        assertThat(writeback.refundNo()).isNull();

        ArgumentCaptor<IdempotencyRecord> recordCaptor = ArgumentCaptor.forClass(IdempotencyRecord.class);
        verify(recordMapper).insert(recordCaptor.capture());
        assertThat(recordCaptor.getValue().getCaller()).isEqualTo("li-pharmacy-workstation");
        assertThat(recordCaptor.getValue().getAction()).isEqualTo("LI-WS-10");
        assertThat(recordCaptor.getValue().getRequestHash())
                .isEqualTo(idempotencyService.hash(new PharmacyPaymentService.PaymentFingerprint(NO, "5001")));
    }

    @Test
    void createPaymentRequiresPassedPharmacistDecision() {
        when(prescriptionPort.getPrescription(NO)).thenReturn(rx("REVIEWED"));

        when(reviewMapper.selectOne(any())).thenReturn(null);
        assertBiz(() -> service.createPayment("k1", new PharmacyPaymentRequest(NO, "5001")), ErrorCode.CONFLICT);

        PharmacyReview rejected = passedReview();
        rejected.setFinalDecision("REJECT");
        when(reviewMapper.selectOne(any())).thenReturn(rejected);
        assertBiz(() -> service.createPayment("k2", new PharmacyPaymentRequest(NO, "5001")), ErrorCode.CONFLICT);

        PharmacyReview undecided = passedReview();
        undecided.setFinalDecision(null);
        when(reviewMapper.selectOne(any())).thenReturn(undecided);
        assertBiz(() -> service.createPayment("k3", new PharmacyPaymentRequest(NO, "5001")), ErrorCode.CONFLICT);

        verifyNoInteractions(paymentPort, drugService, writebackPort);
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    @Test
    void createPaymentRejectsWrongPrescriptionStateOrReviewResult() {
        when(reviewMapper.selectOne(any())).thenReturn(passedReview());

        when(prescriptionPort.getPrescription(NO)).thenReturn(rx("DISPENSED"));
        assertBiz(() -> service.createPayment("k1", new PharmacyPaymentRequest(NO, "5001")), ErrorCode.CONFLICT);

        PrescriptionView reviewRejected = rx("REVIEWED");
        reviewRejected.setReviewResult("REJECT");
        when(prescriptionPort.getPrescription(NO)).thenReturn(reviewRejected);
        assertBiz(() -> service.createPayment("k2", new PharmacyPaymentRequest(NO, "5001")), ErrorCode.CONFLICT);

        verifyNoInteractions(paymentPort, drugService, writebackPort);
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    @Test
    void createPaymentAlreadyWaitPayReturnsOriginalOrderWithoutCallingPayAgain() {
        PrescriptionView waiting = rx("WAIT_PAY");
        waiting.setPayOrderNo("PAY-EXIST");
        waiting.setPayStatus("PAID");
        when(prescriptionPort.getPrescription(NO)).thenReturn(waiting);
        when(reviewMapper.selectOne(any())).thenReturn(passedReview());

        PharmacyPaymentResponse response = service.createPayment(KEY, new PharmacyPaymentRequest(NO, "5001"));

        assertThat(response).isEqualTo(new PharmacyPaymentResponse(NO, "PAY-EXIST", "PAID"));
        verifyNoInteractions(paymentPort, drugService, writebackPort);
    }

    @Test
    void createPaymentStockShortageDoesNotCreateOrder() {
        when(prescriptionPort.getPrescription(NO)).thenReturn(rx("REVIEWED"));
        when(reviewMapper.selectOne(any())).thenReturn(passedReview());
        when(drugService.checkStock(any(StockCheckRequest.class))).thenReturn(new StockCheckResponse(false,
                List.of(new ShortageItem("7", "布洛芬缓释胶囊", new BigDecimal("10"), new BigDecimal("8.000")))));

        assertThatThrownBy(() -> service.createPayment(KEY, new PharmacyPaymentRequest(NO, "5001")))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("布洛芬缓释胶囊")
                .hasMessageContaining("不能创建药费单")
                .extracting(e -> ((BizException) e).errorCode()).isEqualTo(ErrorCode.UNPROCESSABLE);
        verifyNoInteractions(paymentPort, writebackPort);
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    @Test
    void createPaymentRejectsEmptyPrescriptionItems() {
        PrescriptionView rx = rx("REVIEWED");
        rx.setItems(new ArrayList<PrescriptionItemView>());
        when(prescriptionPort.getPrescription(NO)).thenReturn(rx);
        when(reviewMapper.selectOne(any())).thenReturn(passedReview());

        assertBiz(() -> service.createPayment(KEY, new PharmacyPaymentRequest(NO, "5001")),
                ErrorCode.UNPROCESSABLE);
        verifyNoInteractions(paymentPort, drugService, writebackPort);
    }

    @Test
    void createPaymentValidatesIdempotencyKeyPrescriptionNoAndPayer() {
        assertBiz(() -> service.createPayment(null, new PharmacyPaymentRequest(NO, "5001")), ErrorCode.INVALID);
        assertBiz(() -> service.createPayment(" ", new PharmacyPaymentRequest(NO, "5001")), ErrorCode.INVALID);
        assertBiz(() -> service.createPayment("k".repeat(65), new PharmacyPaymentRequest(NO, "5001")),
                ErrorCode.INVALID);
        assertBiz(() -> service.createPayment(KEY, null), ErrorCode.INVALID);
        assertBiz(() -> service.createPayment(KEY, new PharmacyPaymentRequest(" ", "5001")), ErrorCode.INVALID);
        assertBiz(() -> service.createPayment(KEY, new PharmacyPaymentRequest(NO, null)), ErrorCode.INVALID);
        assertBiz(() -> service.createPayment(KEY, new PharmacyPaymentRequest(NO, "abc")), ErrorCode.INVALID);
        assertBiz(() -> service.createPayment(KEY, new PharmacyPaymentRequest(NO, "0")), ErrorCode.INVALID);
        verifyNoInteractions(prescriptionPort, reviewMapper, paymentPort, drugService, writebackPort, recordMapper);
    }

    @Test
    void createPaymentRejectsInconsistentPaymentResponseWithoutWriteback() {
        when(prescriptionPort.getPrescription(NO)).thenReturn(rx("REVIEWED"));
        when(reviewMapper.selectOne(any())).thenReturn(passedReview());
        when(drugService.checkStock(any(StockCheckRequest.class))).thenReturn(new StockCheckResponse(true, List.of()));

        when(paymentPort.createOrder(any(PaymentCreateRequest.class), eq("k-amount")))
                .thenReturn(new PaymentCreateResult("PAY1", "PRESCRIPTION", NO, new BigDecimal("99.00"),
                        "PENDING_PAYMENT"));
        assertBiz(() -> service.createPayment("k-amount", new PharmacyPaymentRequest(NO, "5001")),
                ErrorCode.UNAVAILABLE);

        when(paymentPort.createOrder(any(PaymentCreateRequest.class), eq("k-no-order")))
                .thenReturn(new PaymentCreateResult(" ", "PRESCRIPTION", NO, new BigDecimal(TOTAL),
                        "PENDING_PAYMENT"));
        assertBiz(() -> service.createPayment("k-no-order", new PharmacyPaymentRequest(NO, "5001")),
                ErrorCode.UNAVAILABLE);

        when(paymentPort.createOrder(any(PaymentCreateRequest.class), eq("k-biz")))
                .thenReturn(new PaymentCreateResult("PAY1", "EXAM_ORDER", NO, new BigDecimal(TOTAL),
                        "PENDING_PAYMENT"));
        assertBiz(() -> service.createPayment("k-biz", new PharmacyPaymentRequest(NO, "5001")),
                ErrorCode.UNAVAILABLE);

        when(paymentPort.createOrder(any(PaymentCreateRequest.class), eq("k-status")))
                .thenReturn(new PaymentCreateResult("PAY1", "PRESCRIPTION", NO, new BigDecimal(TOTAL), null));
        assertBiz(() -> service.createPayment("k-status", new PharmacyPaymentRequest(NO, "5001")),
                ErrorCode.UNAVAILABLE);

        verifyNoInteractions(writebackPort);
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    @Test
    void createPaymentExternalFailuresLeaveNoIdempotencyRecord() {
        when(prescriptionPort.getPrescription(NO)).thenReturn(rx("REVIEWED"));
        when(reviewMapper.selectOne(any())).thenReturn(passedReview());
        when(drugService.checkStock(any(StockCheckRequest.class))).thenReturn(new StockCheckResponse(true, List.of()));
        when(paymentPort.createOrder(any(PaymentCreateRequest.class), eq("k-pay-fail")))
                .thenThrow(new BizException(ErrorCode.UNAVAILABLE, "余组 PAY-C01 超时"));

        assertBiz(() -> service.createPayment("k-pay-fail", new PharmacyPaymentRequest(NO, "5001")),
                ErrorCode.UNAVAILABLE);
        verifyNoInteractions(writebackPort);
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));

        when(paymentPort.createOrder(any(PaymentCreateRequest.class), eq("k-wb-fail")))
                .thenReturn(new PaymentCreateResult("PAY1", "PRESCRIPTION", NO, new BigDecimal(TOTAL),
                        "PENDING_PAYMENT"));
        org.mockito.Mockito.doThrow(new BizException(ErrorCode.UNAVAILABLE, "沈组 SH-RX-07 超时"))
                .when(writebackPort).writePharmacyStatus(eq(NO), any(PharmacyStatusWriteback.class), eq("k-wb-fail"));
        assertBiz(() -> service.createPayment("k-wb-fail", new PharmacyPaymentRequest(NO, "5001")),
                ErrorCode.UNAVAILABLE);
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    @Test
    void createPaymentSameKeyReplaysStoredResponse() throws Exception {
        PharmacyPaymentResponse stored = new PharmacyPaymentResponse(NO, "PAY-OLD", "PENDING_PAYMENT");
        when(recordMapper.selectOne(any())).thenReturn(record("li-pharmacy-workstation", "LI-WS-10", KEY,
                idempotencyService.hash(new PharmacyPaymentService.PaymentFingerprint(NO, "5001")), stored));

        PharmacyPaymentResponse replay = service.createPayment(KEY, new PharmacyPaymentRequest(NO, "5001"));

        assertThat(replay).isEqualTo(stored);
        verifyNoInteractions(prescriptionPort, reviewMapper, paymentPort, drugService, writebackPort);
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    @Test
    void paymentStatusReadsLatestPaidStatusFromPaymentOrderWithoutSideEffects() {
        when(paymentPort.getOrder("PAY1")).thenReturn(new PaymentOrderView("PAY1", "PRESCRIPTION", NO,
                "88", new BigDecimal(TOTAL), new BigDecimal(TOTAL), BigDecimal.ZERO, "PAID",
                Instant.parse("2026-12-21T08:40:00Z"), "TX1", null));

        PharmacyPaymentResponse response = service.getPaymentStatus(" " + NO + " ", " PAY1 ");

        assertThat(response.prescriptionNo()).isEqualTo(NO);
        assertThat(response.payOrderNo()).isEqualTo("PAY1");
        assertThat(response.payStatus()).isEqualTo("PAID");
        verify(paymentPort).getOrder("PAY1");
        verifyNoInteractions(prescriptionPort, writebackPort, drugService, reviewMapper, recordMapper);
    }

    @Test
    void paymentStatusRejectsOrderFromAnotherPrescription() {
        when(paymentPort.getOrder("PAY1")).thenReturn(new PaymentOrderView("PAY1", "PRESCRIPTION", "OTHER",
                "88", new BigDecimal(TOTAL), new BigDecimal(TOTAL), BigDecimal.ZERO, "PAID",
                Instant.parse("2026-12-21T08:40:00Z"), "TX1", null));

        assertBiz(() -> service.getPaymentStatus(NO, "PAY1"), ErrorCode.CONFLICT);
        verifyNoInteractions(prescriptionPort, writebackPort, drugService, reviewMapper, recordMapper);
    }

    @Test
    void paymentStatusMapsMissingOrderToNotFound() {
        when(paymentPort.getOrder("PAY-MISSING")).thenReturn(null);

        assertBiz(() -> service.getPaymentStatus(NO, "PAY-MISSING"), ErrorCode.NOT_FOUND);
        verifyNoInteractions(prescriptionPort, writebackPort, drugService, reviewMapper, recordMapper);
    }

    // ------------------------------------------------------------------ helpers

    private static PrescriptionView rx(String status) {
        PrescriptionView rx = new PrescriptionView();
        rx.setPrescriptionId("7001");
        rx.setPrescriptionNo(NO);
        rx.setRegistrationId("1001");
        rx.setPatientId("88");
        rx.setDoctorId("10");
        rx.setDepartmentId("5");
        rx.setPharmacyStatus(status);
        List<PrescriptionItemView> items = new ArrayList<PrescriptionItemView>();
        items.add(item("701", "5", "阿莫西林胶囊", "每次1粒，每日3次", "1", "18.50"));
        items.add(item("702", "7", "布洛芬缓释胶囊", "按需服用", "2", "16.80"));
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
        review.setReviewedAt(Instant.parse("2026-12-21T08:30:00Z"));
        return review;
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
        record.setCreatedAt(Instant.parse("2026-12-21T08:31:00Z"));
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
