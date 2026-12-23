package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.AiReviewRequest;
import com.carelink.li.dto.AiReviewResponse;
import com.carelink.li.dto.InteractionCheckRequest;
import com.carelink.li.dto.InteractionCheckResponse;
import com.carelink.li.dto.PharmacyReviewAiAdvice;
import com.carelink.li.dto.PharmacyReviewAiRequest;
import com.carelink.li.dto.PharmacyStatusWriteback;
import com.carelink.li.dto.ReviewDecisionRequest;
import com.carelink.li.dto.ReviewDecisionResponse;
import com.carelink.li.dto.UncheckedPair;
import com.carelink.li.dto.ref.AllergyItemView;
import com.carelink.li.dto.ref.AllergyView;
import com.carelink.li.dto.ref.PrescriptionItemView;
import com.carelink.li.dto.ref.PrescriptionView;
import com.carelink.li.entity.AiInvokeLog;
import com.carelink.li.entity.IdempotencyRecord;
import com.carelink.li.entity.PharmacyQueue;
import com.carelink.li.entity.PharmacyReview;
import com.carelink.li.mapper.AiInvokeLogMapper;
import com.carelink.li.mapper.IdempotencyRecordMapper;
import com.carelink.li.mapper.PharmacyQueueMapper;
import com.carelink.li.mapper.PharmacyReviewMapper;
import com.carelink.li.port.AllergyQueryPort;
import com.carelink.li.port.PharmacyReviewAiPort;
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
class PharmacyReviewServiceTest {

    private static final String NO = "CF20261221001";
    private static final String KEY = "review-key-1";

    @Mock
    private PrescriptionQueryPort prescriptionPort;
    @Mock
    private PrescriptionWritebackPort writebackPort;
    @Mock
    private AllergyQueryPort allergyPort;
    @Mock
    private PharmacyReviewAiPort aiPort;
    @Mock
    private DrugService drugService;
    @Mock
    private PharmacyReviewMapper reviewMapper;
    @Mock
    private AiInvokeLogMapper logMapper;
    @Mock
    private PharmacistQualificationService qualificationService;
    @Mock
    private IdempotencyRecordMapper recordMapper;
    @Mock
    private PharmacyQueueMapper queueMapper;

    private ObjectMapper objectMapper;
    private IdempotencyService idempotencyService;
    private PharmacyReviewService service;

    @BeforeEach
    void setUp() {
        objectMapper = JsonMapper.builder()
                .addModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .build();
        idempotencyService = new IdempotencyService(recordMapper, objectMapper);
        service = new PharmacyReviewService(prescriptionPort, writebackPort, allergyPort, aiPort, drugService,
                reviewMapper, logMapper, qualificationService, idempotencyService, queueMapper, objectMapper);
    }

    // ------------------------------------------------------------------ LI-WS-08 AI 审方

    @Test
    void aiReviewHappyPathCallsAiAndPersistsAdviceWithoutFinalDecision() {
        when(prescriptionPort.getPrescription(NO)).thenReturn(rx("CALLED"));
        when(allergyPort.getAllergies("88", "1001", "PHARMACY_REVIEW")).thenReturn(allergy("NONE_KNOWN"));
        when(drugService.checkInteractions(any(InteractionCheckRequest.class))).thenReturn(
                new InteractionCheckResponse(false, List.of(), List.of()));
        when(aiPort.analyze(any(PharmacyReviewAiRequest.class)))
                .thenReturn(new PharmacyReviewAiAdvice("PASS", "剂量与适应症相符，可考虑发药", List.of("注意胃肠道反应")));

        AiReviewResponse response = service.generateAiReview(KEY, new AiReviewRequest(NO));

        assertThat(response.prescriptionNo()).isEqualTo(NO);
        assertThat(response.registrationId()).isEqualTo("1001");
        assertThat(response.patientId()).isEqualTo("88");
        assertThat(response.aiSuggestion()).isEqualTo("PASS");
        assertThat(response.aiRemark()).isEqualTo("剂量与适应症相符，可考虑发药");
        assertThat(response.warnings()).contains("注意胃肠道反应");
        assertThat(response.allergyStatus()).isEqualTo("NONE_KNOWN");
        assertThat(response.allergyFetched()).isTrue();
        assertThat(response.interactionUnchecked()).isFalse();

        ArgumentCaptor<PharmacyReviewAiRequest> aiRequestCaptor = ArgumentCaptor.forClass(PharmacyReviewAiRequest.class);
        verify(aiPort).analyze(aiRequestCaptor.capture());
        PharmacyReviewAiRequest aiRequest = aiRequestCaptor.getValue();
        assertThat(aiRequest.sceneCode()).isEqualTo("PHARMACY_REVIEW");
        assertThat(aiRequest.schemaVersion()).isEqualTo("1");
        assertThat(aiRequest.requestId()).isNotBlank();
        assertThat(aiRequest.input().prescriptionNo()).isEqualTo(NO);
        assertThat(aiRequest.input().diagnosis()).isEqualTo("急性咽炎");
        assertThat(aiRequest.input().items()).hasSize(2);
        assertThat(aiRequest.input().allergyStatus()).isEqualTo("NONE_KNOWN");
        assertThat(aiRequest.input().items().get(0).prescriptionItemId()).isEqualTo("701");
        assertThat(aiRequest.input().items().get(0).drugId()).isEqualTo("5");
        assertThat(aiRequest.input().items().get(0).drugNumber()).isEqualByComparingTo("1");

        ArgumentCaptor<PharmacyReview> reviewCaptor = ArgumentCaptor.forClass(PharmacyReview.class);
        verify(reviewMapper).insert(reviewCaptor.capture());
        PharmacyReview inserted = reviewCaptor.getValue();
        assertThat(inserted.getPrescriptionNo()).isEqualTo(NO);
        assertThat(inserted.getRegistrationId()).isEqualTo(1001L);
        assertThat(inserted.getPatientId()).isEqualTo(88L);
        assertThat(inserted.getAiSuggestion()).isEqualTo("PASS");
        assertThat(inserted.getAiRemark()).isEqualTo("剂量与适应症相符，可考虑发药");
        assertThat(inserted.getAllergyStatus()).isEqualTo("NONE_KNOWN");
        assertThat(inserted.getPharmacistId()).isNull();
        assertThat(inserted.getFinalDecision()).isNull();
        assertThat(inserted.getFinalRemark()).isNull();
        assertThat(inserted.getReviewedAt()).isNull();
        assertThat(inserted.getCreatedAt()).isNotNull();

        ArgumentCaptor<AiInvokeLog> logCaptor = ArgumentCaptor.forClass(AiInvokeLog.class);
        verify(logMapper).insert(logCaptor.capture());
        AiInvokeLog log = logCaptor.getValue();
        assertThat(log.getScene()).isEqualTo("PHARMACY_REVIEW");
        assertThat(log.getBizId()).isEqualTo(NO);
        assertThat(log.getRequestId()).isEqualTo(aiRequest.requestId());
        assertThat(log.getRegistrationId()).isEqualTo(1001L);
        assertThat(log.getPatientId()).isEqualTo(88L);
        assertThat(log.getSuccess()).isTrue();
        assertThat(log.getErrorMessage()).isNull();
        assertThat(log.getRequestSummary()).contains("阿莫西林胶囊").doesNotContain("张三");
        assertThat(log.getResponseSummary()).contains("PASS").contains("注意胃肠道反应");

        ArgumentCaptor<IdempotencyRecord> recordCaptor = ArgumentCaptor.forClass(IdempotencyRecord.class);
        verify(recordMapper).insert(recordCaptor.capture());
        assertThat(recordCaptor.getValue().getCaller()).isEqualTo("li-pharmacy-workstation");
        assertThat(recordCaptor.getValue().getAction()).isEqualTo("LI-WS-08");
        assertThat(recordCaptor.getValue().getRequestHash())
                .isEqualTo(idempotencyService.hash(new PharmacyReviewService.AiReviewFingerprint(NO)));
    }

    @Test
    void aiReviewAllergyFailureIsUncheckedAndNeverCallsAi() {
        when(prescriptionPort.getPrescription(NO)).thenReturn(rx("CALLED"));
        when(allergyPort.getAllergies("88", "1001", "PHARMACY_REVIEW"))
                .thenThrow(new BizException(ErrorCode.UNAVAILABLE, "沈组过敏史接口超时"));
        when(drugService.checkInteractions(any(InteractionCheckRequest.class))).thenReturn(
                new InteractionCheckResponse(false, List.of(), List.of()));

        AiReviewResponse response = service.generateAiReview(KEY, new AiReviewRequest(NO));

        assertThat(response.aiSuggestion()).isEqualTo("UNCHECKED");
        assertThat(response.allergyFetched()).isFalse();
        assertThat(response.allergyStatus()).isNull();
        assertThat(response.warnings()).anyMatch(w -> w.contains("过敏史未获取"));
        assertThat(response.aiRemark()).contains("信息不足");
        verify(aiPort, never()).analyze(any());

        PharmacyReview inserted = captureReview();
        assertThat(inserted.getAiSuggestion()).isEqualTo("UNCHECKED");
        assertThat(inserted.getAllergyStatus()).isNull();
        assertThat(inserted.getFinalDecision()).isNull();
        AiInvokeLog log = captureLog();
        assertThat(log.getSuccess()).isFalse();
        assertThat(log.getRequestId()).isNull();
        assertThat(log.getErrorMessage()).contains("过敏史");
    }

    @Test
    void aiReviewAllergyNullResponseOrUnknownStatusIsUnchecked() {
        when(prescriptionPort.getPrescription(NO)).thenReturn(rx("CALLED"));
        when(drugService.checkInteractions(any(InteractionCheckRequest.class))).thenReturn(
                new InteractionCheckResponse(false, List.of(), List.of()));
        when(allergyPort.getAllergies("88", "1001", "PHARMACY_REVIEW")).thenReturn(null);

        AiReviewResponse nullAllergy = service.generateAiReview(KEY, new AiReviewRequest(NO));
        assertThat(nullAllergy.aiSuggestion()).isEqualTo("UNCHECKED");
        assertThat(nullAllergy.allergyFetched()).isFalse();

        when(allergyPort.getAllergies("88", "1001", "PHARMACY_REVIEW")).thenReturn(allergy("UNKNOWN"));
        AiReviewResponse unknown = service.generateAiReview("key-2", new AiReviewRequest(NO));
        assertThat(unknown.aiSuggestion()).isEqualTo("UNCHECKED");
        assertThat(unknown.allergyFetched()).isTrue();
        assertThat(unknown.allergyStatus()).isEqualTo("UNKNOWN");
        assertThat(unknown.warnings()).anyMatch(w -> w.contains("UNKNOWN"));
        verify(aiPort, never()).analyze(any());
    }

    @Test
    void aiReviewInteractionKnowledgeGapIsUnchecked() {
        when(prescriptionPort.getPrescription(NO)).thenReturn(rx("CHECKED_IN"));
        when(allergyPort.getAllergies("88", "1001", "PHARMACY_REVIEW")).thenReturn(allergy("NONE_KNOWN"));
        when(drugService.checkInteractions(any(InteractionCheckRequest.class))).thenReturn(
                new InteractionCheckResponse(true, List.of(new UncheckedPair("5", "7")), List.of()));

        AiReviewResponse response = service.generateAiReview(KEY, new AiReviewRequest(NO));

        assertThat(response.aiSuggestion()).isEqualTo("UNCHECKED");
        assertThat(response.interactionUnchecked()).isTrue();
        assertThat(response.warnings()).anyMatch(w -> w.contains("相互作用"));
        verify(aiPort, never()).analyze(any());
        assertThat(captureReview().getAiSuggestion()).isEqualTo("UNCHECKED");
        assertThat(captureLog().getSuccess()).isFalse();
    }

    @Test
    void aiReviewAiFailureBecomesUncheckedAndIsLogged() {
        when(prescriptionPort.getPrescription(NO)).thenReturn(rx("CALLED"));
        when(allergyPort.getAllergies("88", "1001", "PHARMACY_REVIEW")).thenReturn(allergy("HAS_ALLERGY"));
        when(drugService.checkInteractions(any(InteractionCheckRequest.class))).thenReturn(
                new InteractionCheckResponse(false, List.of(), List.of()));
        when(aiPort.analyze(any(PharmacyReviewAiRequest.class)))
                .thenThrow(new BizException(ErrorCode.UNAVAILABLE, "AI 网关超时"));

        AiReviewResponse response = service.generateAiReview(KEY, new AiReviewRequest(NO));

        assertThat(response.aiSuggestion()).isEqualTo("UNCHECKED");
        assertThat(response.aiRemark()).contains("AI 审方失败");
        assertThat(response.warnings()).anyMatch(w -> w.contains("AI 网关超时"));
        PharmacyReview inserted = captureReview();
        assertThat(inserted.getAiSuggestion()).isEqualTo("UNCHECKED");
        assertThat(inserted.getFinalDecision()).isNull();
        AiInvokeLog log = captureLog();
        assertThat(log.getSuccess()).isFalse();
        assertThat(log.getRequestId()).isNotBlank();
        assertThat(log.getErrorMessage()).contains("AI 网关超时");
    }

    @Test
    void aiReviewInvalidSuggestionIsDowngradedToUncheckedNeverPass() {
        when(prescriptionPort.getPrescription(NO)).thenReturn(rx("CALLED"));
        when(allergyPort.getAllergies("88", "1001", "PHARMACY_REVIEW")).thenReturn(allergy("NONE_KNOWN"));
        when(drugService.checkInteractions(any(InteractionCheckRequest.class))).thenReturn(
                new InteractionCheckResponse(false, List.of(), List.of()));
        when(aiPort.analyze(any(PharmacyReviewAiRequest.class)))
                .thenReturn(new PharmacyReviewAiAdvice("MAYBE", "不合规的输出", List.of()));

        AiReviewResponse response = service.generateAiReview(KEY, new AiReviewRequest(NO));

        assertThat(response.aiSuggestion()).isEqualTo("UNCHECKED");
        assertThat(response.aiRemark()).contains("aiSuggestion 不合法");
        assertThat(captureReview().getAiSuggestion()).isEqualTo("UNCHECKED");
        assertThat(captureLog().getSuccess()).isFalse();
    }

    @Test
    void aiReviewMissingDiagnosisSkipsAiEvenWhenAllergyKnown() {
        PrescriptionView rx = rx("CALLED");
        rx.setDiagnosis("  ");
        when(prescriptionPort.getPrescription(NO)).thenReturn(rx);
        when(allergyPort.getAllergies("88", "1001", "PHARMACY_REVIEW")).thenReturn(allergy("NONE_KNOWN"));
        when(drugService.checkInteractions(any(InteractionCheckRequest.class))).thenReturn(
                new InteractionCheckResponse(false, List.of(), List.of()));

        AiReviewResponse response = service.generateAiReview(KEY, new AiReviewRequest(NO));

        assertThat(response.aiSuggestion()).isEqualTo("UNCHECKED");
        assertThat(response.warnings()).anyMatch(w -> w.contains("诊断"));
        verify(aiPort, never()).analyze(any());
    }

    @Test
    void aiReviewRejectsNonReviewableStateAndMissingPrescription() {
        PrescriptionView reviewed = rx("REVIEWED");
        when(prescriptionPort.getPrescription(NO)).thenReturn(reviewed);
        assertBiz(() -> service.generateAiReview(KEY, new AiReviewRequest(NO)), ErrorCode.CONFLICT);

        PrescriptionView otherNo = rx("CALLED");
        otherNo.setPrescriptionNo("CF-OTHER");
        when(prescriptionPort.getPrescription(NO)).thenReturn(otherNo);
        assertBiz(() -> service.generateAiReview("key-2", new AiReviewRequest(NO)), ErrorCode.UNAVAILABLE);

        when(prescriptionPort.getPrescription(NO)).thenReturn(null);
        assertBiz(() -> service.generateAiReview("key-3", new AiReviewRequest(NO)), ErrorCode.NOT_FOUND);

        verifyNoInteractions(reviewMapper, logMapper, aiPort, allergyPort, drugService, queueMapper);
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    @Test
    void aiReviewValidatesKeyAndBody() {
        assertBiz(() -> service.generateAiReview(null, new AiReviewRequest(NO)), ErrorCode.INVALID);
        assertBiz(() -> service.generateAiReview(" ", new AiReviewRequest(NO)), ErrorCode.INVALID);
        assertBiz(() -> service.generateAiReview("k".repeat(65), new AiReviewRequest(NO)), ErrorCode.INVALID);
        assertBiz(() -> service.generateAiReview(KEY, null), ErrorCode.INVALID);
        assertBiz(() -> service.generateAiReview(KEY, new AiReviewRequest("  ")), ErrorCode.INVALID);
        verifyNoInteractions(prescriptionPort, reviewMapper, logMapper, aiPort, recordMapper);
    }

    @Test
    void aiReviewSameIdempotencyKeyReplaysStoredResult() throws Exception {
        AiReviewResponse stored = new AiReviewResponse("9", NO, "1001", "88", "UNCHECKED", "先前结果",
                List.of("w"), null, false, true);
        when(recordMapper.selectOne(any())).thenReturn(record("li-pharmacy-workstation", "LI-WS-08", KEY,
                idempotencyService.hash(new PharmacyReviewService.AiReviewFingerprint(NO)), stored));

        AiReviewResponse replay = service.generateAiReview(KEY, new AiReviewRequest(NO));

        assertThat(replay).isEqualTo(stored);
        verifyNoInteractions(prescriptionPort, writebackPort, allergyPort, aiPort, drugService, reviewMapper,
                logMapper, qualificationService, queueMapper);
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    // ------------------------------------------------------------------ LI-WS-09 药师最终决定

    @Test
    void decisionPassUpdatesReviewWritesReviewedAndMovesQueueToServing() {
        when(qualificationService.requireOnDutyPharmacist("41")).thenReturn(41L);
        when(prescriptionPort.getPrescription(NO)).thenReturn(rx("CALLED"));
        PharmacyReview review = pendingReview();
        when(reviewMapper.selectOne(any())).thenReturn(review);
        PharmacyQueue queue = queue("CALLING");
        when(queueMapper.selectOne(any())).thenReturn(queue);

        ReviewDecisionResponse response = service.decide("key-pass",
                new ReviewDecisionRequest(NO, "41", "PASS", " 同意发药 "));

        assertThat(response.prescriptionNo()).isEqualTo(NO);
        assertThat(response.pharmacistId()).isEqualTo("41");
        assertThat(response.finalDecision()).isEqualTo("PASS");
        assertThat(response.finalRemark()).isEqualTo("同意发药");
        assertThat(response.reviewedAt()).isNotNull();
        assertThat(response.aiSuggestion()).isEqualTo("UNCHECKED");
        assertThat(response.aiRemark()).isEqualTo("相互作用知识不足");

        ArgumentCaptor<PharmacyReview> reviewCaptor = ArgumentCaptor.forClass(PharmacyReview.class);
        verify(reviewMapper).updateById(reviewCaptor.capture());
        PharmacyReview updated = reviewCaptor.getValue();
        assertThat(updated.getPharmacistId()).isEqualTo(41L);
        assertThat(updated.getFinalDecision()).isEqualTo("PASS");
        assertThat(updated.getFinalRemark()).isEqualTo("同意发药");
        assertThat(updated.getReviewedAt()).isNotNull();
        assertThat(updated.getAiSuggestion()).isEqualTo("UNCHECKED");

        ArgumentCaptor<PharmacyStatusWriteback> writebackCaptor = ArgumentCaptor.forClass(PharmacyStatusWriteback.class);
        verify(writebackPort).writePharmacyStatus(eq(NO), writebackCaptor.capture(), eq("key-pass"));
        PharmacyStatusWriteback writeback = writebackCaptor.getValue();
        assertThat(writeback.pharmacyStatus()).isEqualTo("REVIEWED");
        assertThat(writeback.pharmacistId()).isEqualTo("41");
        assertThat(writeback.reviewResult()).isEqualTo("PASS");
        assertThat(writeback.reviewRemark()).isEqualTo("同意发药");
        assertThat(writeback.returnReason()).isNull();
        assertThat(writeback.checkInTime()).isEqualTo(queue.getCheckInTime());
        assertThat(writeback.callTime()).isEqualTo(queue.getCallTime());

        ArgumentCaptor<PharmacyQueue> queueCaptor = ArgumentCaptor.forClass(PharmacyQueue.class);
        verify(queueMapper).updateById(queueCaptor.capture());
        assertThat(queueCaptor.getValue().getQueueState()).isEqualTo("SERVING");
        assertThat(queueCaptor.getValue().getFinishTime()).isNull();
    }

    @Test
    void decisionRejectWritesRejectedWithReasonAndFinishesQueue() {
        when(qualificationService.requireOnDutyPharmacist("41")).thenReturn(41L);
        when(prescriptionPort.getPrescription(NO)).thenReturn(rx("CHECKED_IN"));
        when(reviewMapper.selectOne(any())).thenReturn(pendingReview());
        PharmacyQueue queue = queue("CALLING");
        when(queueMapper.selectOne(any())).thenReturn(queue);

        ReviewDecisionResponse response = service.decide("key-reject",
                new ReviewDecisionRequest(NO, "41", "REJECT", "重复用药，请医生重开"));

        assertThat(response.finalDecision()).isEqualTo("REJECT");
        ArgumentCaptor<PharmacyStatusWriteback> writebackCaptor = ArgumentCaptor.forClass(PharmacyStatusWriteback.class);
        verify(writebackPort).writePharmacyStatus(eq(NO), writebackCaptor.capture(), eq("key-reject"));
        PharmacyStatusWriteback writeback = writebackCaptor.getValue();
        assertThat(writeback.pharmacyStatus()).isEqualTo("REJECTED");
        assertThat(writeback.reviewResult()).isEqualTo("REJECT");
        assertThat(writeback.returnReason()).isEqualTo("重复用药，请医生重开");
        assertThat(writeback.reviewRemark()).isEqualTo("重复用药，请医生重开");

        ArgumentCaptor<PharmacyQueue> queueCaptor = ArgumentCaptor.forClass(PharmacyQueue.class);
        verify(queueMapper).updateById(queueCaptor.capture());
        assertThat(queueCaptor.getValue().getQueueState()).isEqualTo("DONE");
        assertThat(queueCaptor.getValue().getFinishTime()).isNotNull();
    }

    @Test
    void decisionRejectsUnqualifiedPharmacistBeforeReadingPrescription() {
        when(qualificationService.requireOnDutyPharmacist("42"))
                .thenThrow(new BizException(ErrorCode.FORBIDDEN, "药师当前未在岗: 42"));

        assertBiz(() -> service.decide("key-1", new ReviewDecisionRequest(NO, "42", "PASS", "ok")),
                ErrorCode.FORBIDDEN);
        verifyNoInteractions(prescriptionPort, reviewMapper, writebackPort, queueMapper);
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    @Test
    void decisionValidatesDecisionPharmacistAndRemark() {
        assertBiz(() -> service.decide("key", new ReviewDecisionRequest(NO, "41", "MAYBE", null)),
                ErrorCode.INVALID);
        assertBiz(() -> service.decide("key", new ReviewDecisionRequest(NO, "41", "REJECT", "  ")),
                ErrorCode.INVALID);
        assertBiz(() -> service.decide("key", new ReviewDecisionRequest(NO, "41", "PASS", "x".repeat(501))),
                ErrorCode.INVALID);
        assertBiz(() -> service.decide("key", new ReviewDecisionRequest(NO, "abc", "PASS", null)),
                ErrorCode.INVALID);
        assertBiz(() -> service.decide("key", new ReviewDecisionRequest(NO, null, "PASS", null)),
                ErrorCode.INVALID);
        assertBiz(() -> service.decide("key", null), ErrorCode.INVALID);
        verifyNoInteractions(qualificationService, prescriptionPort, reviewMapper, writebackPort, queueMapper,
                recordMapper);
    }

    @Test
    void decisionRequiresPendingAiReviewAndRejectsRepeatedDecision() {
        when(qualificationService.requireOnDutyPharmacist("41")).thenReturn(41L);
        when(prescriptionPort.getPrescription(NO)).thenReturn(rx("CALLED"));

        when(reviewMapper.selectOne(any())).thenReturn(null);
        assertBiz(() -> service.decide("key-1", new ReviewDecisionRequest(NO, "41", "PASS", null)),
                ErrorCode.CONFLICT);

        PharmacyReview already = pendingReview();
        already.setFinalDecision("PASS");
        already.setPharmacistId(41L);
        when(reviewMapper.selectOne(any())).thenReturn(already);
        assertBiz(() -> service.decide("key-2", new ReviewDecisionRequest(NO, "41", "PASS", null)),
                ErrorCode.CONFLICT);

        verify(reviewMapper, never()).updateById(any(PharmacyReview.class));
        verifyNoInteractions(writebackPort, queueMapper);
    }

    @Test
    void decisionRejectsPrescriptionNotInReviewableState() {
        when(qualificationService.requireOnDutyPharmacist("41")).thenReturn(41L);
        when(prescriptionPort.getPrescription(NO)).thenReturn(rx("REVIEWED"));

        assertBiz(() -> service.decide("key", new ReviewDecisionRequest(NO, "41", "PASS", null)),
                ErrorCode.CONFLICT);
        verifyNoInteractions(reviewMapper, writebackPort, queueMapper);
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    @Test
    void decisionSameKeyReplaysStoredResultWithoutRepeatingWriteback() throws Exception {
        Instant reviewedAt = Instant.parse("2026-12-21T08:30:00Z");
        ReviewDecisionResponse stored = new ReviewDecisionResponse("9", NO, "1001", "88", "41", "PASS", "ok",
                "PASS", "同意发药", reviewedAt);
        when(recordMapper.selectOne(any())).thenReturn(record("41", "LI-WS-09", KEY,
                idempotencyService.hash(new PharmacyReviewService.DecisionFingerprint(NO, "41", "PASS", "同意发药")),
                stored));

        ReviewDecisionResponse replay = service.decide(KEY, new ReviewDecisionRequest(NO, "41", "PASS", "同意发药"));

        assertThat(replay).isEqualTo(stored);
        verifyNoInteractions(qualificationService, prescriptionPort, reviewMapper, writebackPort, queueMapper);
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    // ------------------------------------------------------------------ helpers

    private PharmacyReview captureReview() {
        ArgumentCaptor<PharmacyReview> captor = ArgumentCaptor.forClass(PharmacyReview.class);
        verify(reviewMapper).insert(captor.capture());
        return captor.getValue();
    }

    private AiInvokeLog captureLog() {
        ArgumentCaptor<AiInvokeLog> captor = ArgumentCaptor.forClass(AiInvokeLog.class);
        verify(logMapper).insert(captor.capture());
        return captor.getValue();
    }

    private static PrescriptionView rx(String status) {
        PrescriptionView rx = new PrescriptionView();
        rx.setPrescriptionId("7001");
        rx.setPrescriptionNo(NO);
        rx.setRegistrationId("1001");
        rx.setPatientId("88");
        rx.setDoctorId("10");
        rx.setDepartmentId("5");
        rx.setDiagnosis("急性咽炎");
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

    private static AllergyView allergy(String status) {
        AllergyView view = new AllergyView();
        view.setPatientId("88");
        view.setVersion(1);
        view.setAllergyStatus(status);
        List<AllergyItemView> items = new ArrayList<AllergyItemView>();
        if ("HAS_ALLERGY".equals(status)) {
            AllergyItemView allergy = new AllergyItemView();
            allergy.setAllergyId("301");
            allergy.setAllergyType("DRUG");
            allergy.setAllergenName("青霉素");
            allergy.setReaction("皮疹");
            allergy.setSeverity("MODERATE");
            allergy.setSourceType("STAFF_RECORDED");
            allergy.setStatus("CONFIRMED");
            items.add(allergy);
        }
        view.setItems(items);
        return view;
    }

    private static PharmacyReview pendingReview() {
        PharmacyReview review = new PharmacyReview();
        review.setId(9L);
        review.setPrescriptionNo(NO);
        review.setRegistrationId(1001L);
        review.setPatientId(88L);
        review.setAiSuggestion("UNCHECKED");
        review.setAiRemark("相互作用知识不足");
        review.setAllergyStatus("NONE_KNOWN");
        review.setCreatedAt(Instant.parse("2026-12-21T08:20:00Z"));
        review.setUpdatedAt(Instant.parse("2026-12-21T08:20:00Z"));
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
                });
    }
}
