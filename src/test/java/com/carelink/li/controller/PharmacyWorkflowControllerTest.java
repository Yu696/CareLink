package com.carelink.li.controller;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.AiReviewRequest;
import com.carelink.li.dto.AiReviewResponse;
import com.carelink.li.dto.DispenseItemView;
import com.carelink.li.dto.PharmacyDispenseRequest;
import com.carelink.li.dto.PharmacyDispenseResponse;
import com.carelink.li.dto.PharmacyPaymentRequest;
import com.carelink.li.dto.PharmacyPaymentResponse;
import com.carelink.li.dto.PharmacyStatusWriteback.ShortageDetail;
import com.carelink.li.dto.ReviewDecisionRequest;
import com.carelink.li.dto.ReviewDecisionResponse;
import com.carelink.li.service.PharmacyDispenseService;
import com.carelink.li.service.PharmacyPaymentService;
import com.carelink.li.service.PharmacyReviewService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"DB_PASSWORD=unit-test-only"})
@AutoConfigureMockMvc
class PharmacyWorkflowControllerTest {

    private static final String NO = "CF20261221001";
    private static final String REVIEWS = "/api/li/v1/pharmacy-reviews";
    private static final String PAYMENTS = "/api/li/v1/pharmacy-payments";
    private static final String DISPENSES = "/api/li/v1/pharmacy-dispenses";

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private PharmacyReviewService reviewService;
    @MockBean
    private PharmacyPaymentService paymentService;
    @MockBean
    private PharmacyDispenseService dispenseService;

    // ------------------------------------------------------------------ LI-WS-08

    @Test
    void aiReviewReturnsAdviceWithUncheckedDetails() throws Exception {
        when(reviewService.generateAiReview(eq("ai-key"), any(AiReviewRequest.class)))
                .thenReturn(new AiReviewResponse("9", NO, "1001", "88", "UNCHECKED", "审方所需信息不足：过敏史未获取",
                        List.of("过敏史未获取: timeout"), null, false, true));

        mockMvc.perform(post(REVIEWS + "/ai")
                        .header("Idempotency-Key", "ai-key")
                        .header("X-Request-Id", "trace-ai")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prescriptionNo\":\"CF20261221001\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.traceId").value("trace-ai"))
                .andExpect(jsonPath("$.data.reviewId").value("9"))
                .andExpect(jsonPath("$.data.prescriptionNo").value(NO))
                .andExpect(jsonPath("$.data.aiSuggestion").value("UNCHECKED"))
                .andExpect(jsonPath("$.data.aiRemark").value("审方所需信息不足：过敏史未获取"))
                .andExpect(jsonPath("$.data.warnings[0]").value("过敏史未获取: timeout"))
                .andExpect(jsonPath("$.data.allergyStatus").value(nullValue()))
                .andExpect(jsonPath("$.data.allergyFetched").value(false))
                .andExpect(jsonPath("$.data.interactionUnchecked").value(true));

        verify(reviewService).generateAiReview(eq("ai-key"),
                org.mockito.ArgumentMatchers.argThat(r -> r != null && NO.equals(r.prescriptionNo())));
    }

    @Test
    void aiReviewWithoutKeyIs400() throws Exception {
        when(reviewService.generateAiReview(isNull(), any(AiReviewRequest.class)))
                .thenThrow(new BizException(ErrorCode.INVALID, "Idempotency-Key 必填且长度需为 1～64"));

        mockMvc.perform(post(REVIEWS + "/ai").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prescriptionNo\":\"CF20261221001\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.data").value(nullValue()));
    }

    // ------------------------------------------------------------------ LI-WS-09

    @Test
    void decisionReturnsFinalPassResult() throws Exception {
        Instant reviewedAt = Instant.parse("2026-12-21T08:30:00Z");
        when(reviewService.decide(eq("dec-key"), any(ReviewDecisionRequest.class)))
                .thenReturn(new ReviewDecisionResponse("9", NO, "1001", "88", "41", "PASS", "可考虑发药",
                        "PASS", "同意发药", reviewedAt));

        mockMvc.perform(post(REVIEWS + "/decision")
                        .header("Idempotency-Key", "dec-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prescriptionNo\":\"CF20261221001\",\"pharmacistId\":\"41\","
                                + "\"finalDecision\":\"PASS\",\"finalRemark\":\"同意发药\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.finalDecision").value("PASS"))
                .andExpect(jsonPath("$.data.finalRemark").value("同意发药"))
                .andExpect(jsonPath("$.data.pharmacistId").value("41"))
                .andExpect(jsonPath("$.data.aiSuggestion").value("PASS"))
                .andExpect(jsonPath("$.data.reviewedAt").value("2026-12-21T08:30:00Z"));

        verify(reviewService).decide(eq("dec-key"), org.mockito.ArgumentMatchers.argThat(r ->
                r != null && NO.equals(r.prescriptionNo()) && "41".equals(r.pharmacistId())
                        && "PASS".equals(r.finalDecision()) && "同意发药".equals(r.finalRemark())));
    }

    @Test
    void decisionInvalidDecisionIs400() throws Exception {
        when(reviewService.decide(eq("dec-key"), any(ReviewDecisionRequest.class)))
                .thenThrow(new BizException(ErrorCode.INVALID, "finalDecision 只能为 PASS 或 REJECT"));

        mockMvc.perform(post(REVIEWS + "/decision")
                        .header("Idempotency-Key", "dec-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prescriptionNo\":\"CF20261221001\",\"pharmacistId\":\"41\","
                                + "\"finalDecision\":\"MAYBE\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("finalDecision 只能为 PASS 或 REJECT"));
    }

    @Test
    void decisionForbiddenMaps403() throws Exception {
        when(reviewService.decide(eq("dec-key"), any(ReviewDecisionRequest.class)))
                .thenThrow(new BizException(ErrorCode.FORBIDDEN, "药师当前未在岗: 42"));

        mockMvc.perform(post(REVIEWS + "/decision")
                        .header("Idempotency-Key", "dec-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prescriptionNo\":\"CF20261221001\",\"pharmacistId\":\"42\","
                                + "\"finalDecision\":\"PASS\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("药师当前未在岗: 42"))
                .andExpect(jsonPath("$.data").value(nullValue()));
    }

    // ------------------------------------------------------------------ LI-WS-10

    @Test
    void createPaymentReturnsOrderAndPassesHeaderAndBody() throws Exception {
        when(paymentService.createPayment(eq("pay-key"), any(PharmacyPaymentRequest.class)))
                .thenReturn(new PharmacyPaymentResponse(NO, "PAY1", "PENDING_PAYMENT"));

        mockMvc.perform(post(PAYMENTS)
                        .header("Idempotency-Key", "pay-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prescriptionNo\":\"CF20261221001\",\"payerUserId\":\"5001\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.prescriptionNo").value(NO))
                .andExpect(jsonPath("$.data.payOrderNo").value("PAY1"))
                .andExpect(jsonPath("$.data.payStatus").value("PENDING_PAYMENT"));

        verify(paymentService).createPayment(eq("pay-key"), org.mockito.ArgumentMatchers.argThat(r ->
                r != null && NO.equals(r.prescriptionNo()) && "5001".equals(r.payerUserId())));
    }

    @Test
    void createPaymentStockShortageMaps422() throws Exception {
        when(paymentService.createPayment(eq("pay-key"), any(PharmacyPaymentRequest.class)))
                .thenThrow(new BizException(ErrorCode.UNPROCESSABLE,
                        "药品库存不足，不能创建药费单: 布洛芬缓释胶囊(需 10，库存 8.000)"));

        mockMvc.perform(post(PAYMENTS)
                        .header("Idempotency-Key", "pay-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prescriptionNo\":\"CF20261221001\",\"payerUserId\":\"5001\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value(422))
                .andExpect(jsonPath("$.message").value(
                        "药品库存不足，不能创建药费单: 布洛芬缓释胶囊(需 10，库存 8.000)"));
    }

    // ------------------------------------------------------------------ LI-WS-11

    @Test
    void dispenseReturnsDispensedRecordWithItems() throws Exception {
        Instant dispensedAt = Instant.parse("2026-12-21T08:40:00Z");
        when(dispenseService.dispense(eq("disp-key"), any(PharmacyDispenseRequest.class)))
                .thenReturn(new PharmacyDispenseResponse(NO, "DISPENSED", "PAID", "PAY1", "9", dispensedAt, "41",
                        List.of(new DispenseItemView("701", "5", "阿莫西林胶囊", new BigDecimal("1"),
                                new BigDecimal("120.000"), new BigDecimal("119.000"))),
                        List.of(), null, null));

        mockMvc.perform(post(DISPENSES)
                        .header("Idempotency-Key", "disp-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prescriptionNo\":\"CF20261221001\",\"payOrderNo\":\"PAY1\",\"pharmacistId\":\"41\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.prescriptionNo").value(NO))
                .andExpect(jsonPath("$.data.pharmacyStatus").value("DISPENSED"))
                .andExpect(jsonPath("$.data.payStatus").value("PAID"))
                .andExpect(jsonPath("$.data.dispenseId").value("9"))
                .andExpect(jsonPath("$.data.dispensedAt").value("2026-12-21T08:40:00Z"))
                .andExpect(jsonPath("$.data.items[0].prescriptionItemId").value("701"))
                .andExpect(jsonPath("$.data.items[0].drugId").value("5"))
                .andExpect(jsonPath("$.data.items[0].stockBefore").value(120.0))
                .andExpect(jsonPath("$.data.items[0].stockAfter").value(119.0))
                .andExpect(jsonPath("$.data.refundNo").value(nullValue()));

        verify(dispenseService).dispense(eq("disp-key"), org.mockito.ArgumentMatchers.argThat(r ->
                r != null && NO.equals(r.prescriptionNo()) && "PAY1".equals(r.payOrderNo())
                        && "41".equals(r.pharmacistId())));
    }

    @Test
    void dispenseShortageRefundedResponseExposesRefundAndShortages() throws Exception {
        when(dispenseService.dispense(eq("disp-key"), any(PharmacyDispenseRequest.class)))
                .thenReturn(new PharmacyDispenseResponse(NO, "RETURNED", "REFUNDED", "PAY1", null, null, "41",
                        List.of(),
                        List.of(new ShortageDetail("702", "7", new BigDecimal("10"), new BigDecimal("8.000"))),
                        "RF1", "药品库存不足，处方退回：布洛芬缓释胶囊(需 10，库存 8.000)"));

        mockMvc.perform(post(DISPENSES)
                        .header("Idempotency-Key", "disp-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prescriptionNo\":\"CF20261221001\",\"payOrderNo\":\"PAY1\",\"pharmacistId\":\"41\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.pharmacyStatus").value("RETURNED"))
                .andExpect(jsonPath("$.data.payStatus").value("REFUNDED"))
                .andExpect(jsonPath("$.data.refundNo").value("RF1"))
                .andExpect(jsonPath("$.data.shortages[0].prescriptionItemId").value("702"))
                .andExpect(jsonPath("$.data.shortages[0].drugId").value("7"))
                .andExpect(jsonPath("$.data.shortages[0].requiredQuantity").value(10))
                .andExpect(jsonPath("$.data.shortages[0].stockQuantity").value(8.0))
                .andExpect(jsonPath("$.data.returnReason").value("药品库存不足，处方退回：布洛芬缓释胶囊(需 10，库存 8.000)"));
    }

    @Test
    void dispenseConflictMaps409() throws Exception {
        when(dispenseService.dispense(eq("disp-key"), any(PharmacyDispenseRequest.class)))
                .thenThrow(new BizException(ErrorCode.CONFLICT, "缴费单尚未支付，不能发药"));

        mockMvc.perform(post(DISPENSES)
                        .header("Idempotency-Key", "disp-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prescriptionNo\":\"CF20261221001\",\"payOrderNo\":\"PAY1\",\"pharmacistId\":\"41\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(409))
                .andExpect(jsonPath("$.message").value("缴费单尚未支付，不能发药"));
    }
}
