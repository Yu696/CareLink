package com.carelink.li.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.carelink.li.dto.AiReviewRequest;
import com.carelink.li.dto.AiReviewResponse;
import com.carelink.li.dto.PaymentCreateRequest;
import com.carelink.li.dto.PaymentCreateResult;
import com.carelink.li.dto.PaymentOrderView;
import com.carelink.li.dto.PharmacyDispenseRequest;
import com.carelink.li.dto.PharmacyDispenseResponse;
import com.carelink.li.dto.PharmacyPaymentRequest;
import com.carelink.li.dto.PharmacyPaymentResponse;
import com.carelink.li.dto.PharmacyReviewAiAdvice;
import com.carelink.li.dto.PharmacyReviewAiRequest;
import com.carelink.li.dto.PharmacyStatusWriteback;
import com.carelink.li.dto.ReviewDecisionRequest;
import com.carelink.li.dto.ReviewDecisionResponse;
import com.carelink.li.dto.ref.AllergyItemView;
import com.carelink.li.dto.ref.AllergyView;
import com.carelink.li.dto.ref.DoctorBriefView;
import com.carelink.li.dto.ref.PrescriptionItemView;
import com.carelink.li.dto.ref.PrescriptionView;
import com.carelink.li.entity.AiInvokeLog;
import com.carelink.li.entity.DrugInfo;
import com.carelink.li.entity.IdempotencyRecord;
import com.carelink.li.entity.PharmacyDispense;
import com.carelink.li.entity.PharmacyDispenseItem;
import com.carelink.li.entity.PharmacyQueue;
import com.carelink.li.entity.PharmacyReview;
import com.carelink.li.mapper.AiInvokeLogMapper;
import com.carelink.li.mapper.DrugInfoMapper;
import com.carelink.li.mapper.IdempotencyRecordMapper;
import com.carelink.li.mapper.PharmacyDispenseItemMapper;
import com.carelink.li.mapper.PharmacyDispenseMapper;
import com.carelink.li.mapper.PharmacyQueueMapper;
import com.carelink.li.mapper.PharmacyReviewMapper;
import com.carelink.li.port.AllergyQueryPort;
import com.carelink.li.port.PaymentPort;
import com.carelink.li.port.PharmacyCheckInPort;
import com.carelink.li.port.PharmacyReviewAiPort;
import com.carelink.li.port.PrescriptionQueryPort;
import com.carelink.li.port.PrescriptionWritebackPort;
import com.carelink.li.port.StaffDirectoryPort;
import com.carelink.li.service.PharmacyDispenseService;
import com.carelink.li.service.PharmacyPaymentService;
import com.carelink.li.service.PharmacyReviewService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 真实 MySQL 全流程集成测试（默认跳过；CARELINK_MYSQL_IT=true 且提供 DB_USERNAME/DB_PASSWORD 时运行）。
 * <p>用真实的 MyBatis Mapper 跑：AI 审方 → 药师 PASS 决定 → 建药费单 → 发药扣库存 → 幂等重放 →
 * 本地已有发药记录时补回写不再扣库存；同时验证 pharmacy_review / ai_invoke_log / pharmacy_dispense /
 * pharmacy_dispense_item / idempotency_record / pharmacy_queue 的真实 SQL 与事务提交。跨组端口用 Mockito
 * 模拟（本机没有沈组/余组/AI 服务），测试结束清理数据并恢复库存。</p>
 */
@EnabledIfEnvironmentVariable(named = "CARELINK_MYSQL_IT", matches = "true")
@SpringBootTest
class PharmacyWorkflowMySqlTest {

    @Autowired
    private PharmacyReviewService reviewService;
    @Autowired
    private PharmacyPaymentService paymentService;
    @Autowired
    private PharmacyDispenseService dispenseService;
    @Autowired
    private PharmacyReviewMapper reviewMapper;
    @Autowired
    private AiInvokeLogMapper logMapper;
    @Autowired
    private PharmacyDispenseMapper dispenseMapper;
    @Autowired
    private PharmacyDispenseItemMapper dispenseItemMapper;
    @Autowired
    private PharmacyQueueMapper queueMapper;
    @Autowired
    private IdempotencyRecordMapper recordMapper;
    @Autowired
    private DrugInfoMapper drugInfoMapper;

    @MockBean
    private PrescriptionQueryPort prescriptionPort;
    @MockBean
    private PrescriptionWritebackPort writebackPort;
    @MockBean
    private AllergyQueryPort allergyPort;
    @MockBean
    private PharmacyReviewAiPort aiPort;
    @MockBean
    private PaymentPort paymentPort;
    @MockBean
    private StaffDirectoryPort staffDirectoryPort;
    @MockBean
    private PharmacyCheckInPort checkInPort;

    @Test
    void fullPharmacyFlowRunsAgainstRealMySqlAndCleansUp() {
        String suffix = String.valueOf(System.nanoTime());
        String no = "WF" + suffix;
        String payOrderNo = "PAY" + suffix;
        String aiKey = "it-ai-" + suffix;
        String decKey = "it-dec-" + suffix;
        String payKey = "it-pay-" + suffix;
        String dispKey = "it-disp1-" + suffix;
        String dispKey2 = "it-disp2-" + suffix;
        List<String> keys = new ArrayList<String>(List.of(aiKey, decKey, payKey, dispKey, dispKey2));

        DrugInfo drug5 = drugInfoMapper.selectById(5L);
        DrugInfo drug7 = drugInfoMapper.selectById(7L);
        BigDecimal originalStock5 = drug5.getStockQuantity();
        BigDecimal originalStock7 = drug7.getStockQuantity();
        Long queueId = null;

        // 沈组处方药房状态（不是队列状态）：叫号后应为 CALLED；后续由 SH-RX-07 回写推进
        AtomicReference<String> rxStatus = new AtomicReference<String>("CALLED");
        try {
            // ---------- 跨组替身：沈组处方随 SH-RX-07 回写推进状态；余组支付/目录/AI/过敏按契约返回 ----------
            when(prescriptionPort.getPrescription(no)).thenAnswer(inv -> rx(no, rxStatus.get(), payOrderNo));
            List<PharmacyStatusWriteback> writebacks = new ArrayList<PharmacyStatusWriteback>();
            doAnswer(inv -> {
                PharmacyStatusWriteback wb = inv.getArgument(1);
                writebacks.add(wb);
                rxStatus.set(wb.pharmacyStatus());
                return null;
            }).when(writebackPort).writePharmacyStatus(eq(no), any(PharmacyStatusWriteback.class), anyString());
            when(allergyPort.getAllergies("88", "1001", "PHARMACY_REVIEW")).thenReturn(allergy());
            when(aiPort.analyze(any(PharmacyReviewAiRequest.class)))
                    .thenReturn(new PharmacyReviewAiAdvice("PASS", "可考虑发药，需观察胃肠道反应", List.of("注意胃肠道反应")));
            DoctorBriefView.Department pharmacy = new DoctorBriefView.Department("30", "药学部", true, null);
            when(staffDirectoryPort.findDoctor("41", "PHARMACIST", "30"))
                    .thenReturn(Optional.of(new DoctorBriefView("41", "药师甲", "主管药师", null,
                            List.of("药学"), "ACTIVE", List.of(pharmacy))));
            when(paymentPort.createOrder(any(PaymentCreateRequest.class), eq(payKey)))
                    .thenReturn(new PaymentCreateResult(payOrderNo, "PRESCRIPTION", no, new BigDecimal("52.10"),
                            "PENDING_PAYMENT"));
            when(paymentPort.getOrder(payOrderNo)).thenReturn(new PaymentOrderView(payOrderNo, "PRESCRIPTION", no,
                    "88", new BigDecimal("52.10"), new BigDecimal("52.10"), BigDecimal.ZERO, "PAID",
                    Instant.parse("2026-12-21T08:35:00Z"), "TXN-IT-1", null));

            // 先真实写一条 CALLING 的队列记录，验证审方决定/发药后的状态推进
            Instant checkIn = Instant.parse("2026-12-21T08:10:00Z");
            PharmacyQueue queue = new PharmacyQueue();
            queue.setPrescriptionNo(no);
            queue.setRegistrationId(1001L);
            queue.setPatientId(88L);
            queue.setQueueNumber((queueMapper.selectMaxQueueNumber() == null ? 0 : queueMapper.selectMaxQueueNumber()) + 1);
            queue.setQueueState("CALLING");
            queue.setCheckInTime(checkIn);
            queue.setCallTime(Instant.parse("2026-12-21T08:20:00Z"));
            queue.setPharmacistId(41L);
            queue.setCreatedAt(checkIn);
            queue.setUpdatedAt(checkIn);
            queueMapper.insert(queue);
            queueId = queue.getId();
            assertThat(queueId).isNotNull();

            // ---------- LI-WS-08 AI 审方 ----------
            AiReviewResponse ai = reviewService.generateAiReview(aiKey, new AiReviewRequest(no));
            assertThat(ai.aiSuggestion()).isEqualTo("PASS");
            assertThat(ai.allergyFetched()).isTrue();
            assertThat(ai.allergyStatus()).isEqualTo("HAS_ALLERGY");
            assertThat(ai.interactionUnchecked()).isFalse();
            assertThat(ai.warnings()).contains("注意胃肠道反应");
            assertThat(ai.reviewId()).isNotBlank();

            PharmacyReview storedReview = reviewMapper.selectById(Long.valueOf(ai.reviewId()));
            assertThat(storedReview).isNotNull();
            assertThat(storedReview.getPrescriptionNo()).isEqualTo(no);
            assertThat(storedReview.getRegistrationId()).isEqualTo(1001L);
            assertThat(storedReview.getPatientId()).isEqualTo(88L);
            assertThat(storedReview.getAiSuggestion()).isEqualTo("PASS");
            assertThat(storedReview.getAllergyStatus()).isEqualTo("HAS_ALLERGY");
            assertThat(storedReview.getPharmacistId()).isNull();
            assertThat(storedReview.getFinalDecision()).isNull();
            assertThat(storedReview.getReviewedAt()).isNull();

            List<AiInvokeLog> logs = logMapper.selectList(Wrappers.<AiInvokeLog>lambdaQuery()
                    .eq(AiInvokeLog::getScene, "PHARMACY_REVIEW").eq(AiInvokeLog::getBizId, no));
            assertThat(logs).hasSize(1);
            assertThat(logs.get(0).getSuccess()).isTrue();
            assertThat(logs.get(0).getRequestId()).isNotBlank();
            assertThat(logs.get(0).getRegistrationId()).isEqualTo(1001L);
            assertThat(logs.get(0).getRequestSummary()).contains("阿莫西林胶囊").doesNotContain("姓名");

            // 幂等重放：不再新增审方记录与 AI 日志
            AiReviewResponse aiReplay = reviewService.generateAiReview(aiKey, new AiReviewRequest(no));
            assertThat(aiReplay).isEqualTo(ai);
            assertThat(reviewMapper.selectCount(Wrappers.<PharmacyReview>lambdaQuery()
                    .eq(PharmacyReview::getPrescriptionNo, no))).isEqualTo(1L);
            assertThat(logMapper.selectCount(Wrappers.<AiInvokeLog>lambdaQuery()
                    .eq(AiInvokeLog::getBizId, no))).isEqualTo(1L);

            // ---------- LI-WS-09 药师最终决定 PASS ----------
            ReviewDecisionResponse decision = reviewService.decide(decKey,
                    new ReviewDecisionRequest(no, "41", "PASS", "同意发药"));
            assertThat(decision.finalDecision()).isEqualTo("PASS");
            assertThat(decision.pharmacistId()).isEqualTo("41");
            assertThat(decision.reviewedAt()).isNotNull();
            PharmacyReview decided = reviewMapper.selectById(Long.valueOf(ai.reviewId()));
            assertThat(decided.getPharmacistId()).isEqualTo(41L);
            assertThat(decided.getFinalDecision()).isEqualTo("PASS");
            assertThat(decided.getFinalRemark()).isEqualTo("同意发药");
            assertThat(decided.getReviewedAt()).isNotNull();
            assertThat(decided.getAiSuggestion()).isEqualTo("PASS");
            assertThat(writebacks).hasSize(1);
            assertThat(writebacks.get(0).pharmacyStatus()).isEqualTo("REVIEWED");
            assertThat(writebacks.get(0).reviewResult()).isEqualTo("PASS");
            assertThat(writebacks.get(0).pharmacistId()).isEqualTo("41");
            assertThat(queueMapper.selectById(queueId).getQueueState()).isEqualTo("SERVING");

            // ---------- LI-WS-10 创建药费单 ----------
            PharmacyPaymentResponse payment = paymentService.createPayment(payKey,
                    new PharmacyPaymentRequest(no, "5001"));
            assertThat(payment.payOrderNo()).isEqualTo(payOrderNo);
            assertThat(payment.payStatus()).isEqualTo("PENDING_PAYMENT");
            assertThat(writebacks).hasSize(2);
            PharmacyStatusWriteback waitPay = writebacks.get(1);
            assertThat(waitPay.pharmacyStatus()).isEqualTo("WAIT_PAY");
            assertThat(waitPay.payOrderNo()).isEqualTo(payOrderNo);
            assertThat(waitPay.payStatus()).isEqualTo("PENDING_PAYMENT");
            assertThat(waitPay.payerUserId()).isEqualTo("5001");
            assertThat(waitPay.pharmacistId()).isEqualTo("41");

            // ---------- LI-WS-11 发药扣库存 ----------
            PharmacyDispenseResponse dispensed = dispenseService.dispense(dispKey,
                    new PharmacyDispenseRequest(no, payOrderNo, "41"));
            assertThat(dispensed.pharmacyStatus()).isEqualTo("DISPENSED");
            assertThat(dispensed.payStatus()).isEqualTo("PAID");
            assertThat(dispensed.dispenseId()).isNotBlank();
            assertThat(dispensed.dispensedAt()).isNotNull();
            assertThat(dispensed.items()).hasSize(2);
            assertThat(dispensed.items().get(0).prescriptionItemId()).isEqualTo("701");
            assertThat(dispensed.items().get(0).drugId()).isEqualTo("5");
            assertThat(dispensed.items().get(0).stockBefore()).isEqualByComparingTo(originalStock5);
            assertThat(dispensed.items().get(0).stockAfter()).isEqualByComparingTo(originalStock5.subtract(new BigDecimal("1")));
            assertThat(dispensed.items().get(1).drugId()).isEqualTo("7");
            assertThat(dispensed.items().get(1).stockBefore()).isEqualByComparingTo(originalStock7);
            assertThat(dispensed.items().get(1).stockAfter()).isEqualByComparingTo(originalStock7.subtract(new BigDecimal("2")));

            BigDecimal expectedStock5 = originalStock5.subtract(new BigDecimal("1"));
            BigDecimal expectedStock7 = originalStock7.subtract(new BigDecimal("2"));
            assertThat(drugInfoMapper.selectById(5L).getStockQuantity()).isEqualByComparingTo(expectedStock5);
            assertThat(drugInfoMapper.selectById(7L).getStockQuantity()).isEqualByComparingTo(expectedStock7);

            PharmacyDispense dispenseRow = dispenseMapper.selectById(Long.valueOf(dispensed.dispenseId()));
            assertThat(dispenseRow.getPrescriptionNo()).isEqualTo(no);
            assertThat(dispenseRow.getRegistrationId()).isEqualTo(1001L);
            assertThat(dispenseRow.getPatientId()).isEqualTo(88L);
            assertThat(dispenseRow.getPayOrderNo()).isEqualTo(payOrderNo);
            assertThat(dispenseRow.getPayStatus()).isEqualTo("PAID");
            assertThat(dispenseRow.getPharmacistId()).isEqualTo(41L);
            assertThat(dispenseRow.getStockDeducted()).isTrue();
            assertThat(dispenseRow.getDispensedAt()).isNotNull();

            List<PharmacyDispenseItem> dispenseItems = dispenseItemMapper.selectList(
                    Wrappers.<PharmacyDispenseItem>lambdaQuery()
                            .eq(PharmacyDispenseItem::getDispenseId, dispenseRow.getId())
                            .orderByAsc(PharmacyDispenseItem::getId));
            assertThat(dispenseItems).hasSize(2);
            assertThat(dispenseItems.get(0).getPrescriptionItemId()).isEqualTo(701L);
            assertThat(dispenseItems.get(0).getDrugId()).isEqualTo(5L);
            assertThat(dispenseItems.get(0).getDrugName()).isEqualTo("阿莫西林胶囊");
            assertThat(dispenseItems.get(0).getQuantity()).isEqualByComparingTo("1");
            assertThat(dispenseItems.get(0).getStockBefore()).isEqualByComparingTo(originalStock5);
            assertThat(dispenseItems.get(0).getStockAfter()).isEqualByComparingTo(expectedStock5);
            assertThat(dispenseItems.get(1).getPrescriptionItemId()).isEqualTo(702L);
            assertThat(dispenseItems.get(1).getDrugId()).isEqualTo(7L);
            assertThat(dispenseItems.get(1).getStockBefore()).isEqualByComparingTo(originalStock7);
            assertThat(dispenseItems.get(1).getStockAfter()).isEqualByComparingTo(expectedStock7);

            assertThat(writebacks).hasSize(3);
            PharmacyStatusWriteback dispensedWb = writebacks.get(2);
            assertThat(dispensedWb.pharmacyStatus()).isEqualTo("DISPENSED");
            assertThat(dispensedWb.dispensedAt()).isEqualTo(dispensed.dispensedAt());
            assertThat(dispensedWb.payStatus()).isEqualTo("PAID");
            assertThat(dispensedWb.payOrderNo()).isEqualTo(payOrderNo);
            assertThat(dispensedWb.pharmacistId()).isEqualTo("41");
            assertThat(dispensedWb.transactionNo()).isEqualTo("TXN-IT-1");
            PharmacyQueue doneQueue = queueMapper.selectById(queueId);
            assertThat(doneQueue.getQueueState()).isEqualTo("DONE");
            assertThat(doneQueue.getFinishTime()).isNotNull();

            // 同一 Idempotency-Key 重放：不重复扣库存、记录不新增
            PharmacyDispenseResponse dispenseReplay = dispenseService.dispense(dispKey,
                    new PharmacyDispenseRequest(no, payOrderNo, "41"));
            assertThat(dispenseReplay).isEqualTo(dispensed);
            assertThat(drugInfoMapper.selectById(5L).getStockQuantity()).isEqualByComparingTo(expectedStock5);
            assertThat(drugInfoMapper.selectById(7L).getStockQuantity()).isEqualByComparingTo(expectedStock7);
            assertThat(dispenseMapper.selectCount(Wrappers.<PharmacyDispense>lambdaQuery()
                    .eq(PharmacyDispense::getPrescriptionNo, no))).isEqualTo(1L);
            assertThat(dispenseItemMapper.selectCount(Wrappers.<PharmacyDispenseItem>lambdaQuery()
                    .eq(PharmacyDispenseItem::getPrescriptionNo, no))).isEqualTo(2L);
            assertThat(writebacks).hasSize(3);

            // 沈组尚未变成 DISPENSED 时用新 key 重试：命中本地已有发药记录，只补回写，不再扣库存
            rxStatus.set("WAIT_PAY");
            PharmacyDispenseResponse rewriteback = dispenseService.dispense(dispKey2,
                    new PharmacyDispenseRequest(no, payOrderNo, "41"));
            assertThat(rewriteback.pharmacyStatus()).isEqualTo("DISPENSED");
            assertThat(rewriteback.dispenseId()).isEqualTo(dispensed.dispenseId());
            assertThat(drugInfoMapper.selectById(5L).getStockQuantity()).isEqualByComparingTo(expectedStock5);
            assertThat(drugInfoMapper.selectById(7L).getStockQuantity()).isEqualByComparingTo(expectedStock7);
            assertThat(writebacks).hasSize(4);
            assertThat(writebacks.get(3).pharmacyStatus()).isEqualTo("DISPENSED");
            assertThat(rewriteback.dispensedAt()).isNotNull();
            assertThat(writebacks.get(3).dispensedAt()).isNotNull();
            verify(writebackPort, times(4)).writePharmacyStatus(eq(no), any(PharmacyStatusWriteback.class), anyString());
        } finally {
            dispenseItemMapper.delete(Wrappers.<PharmacyDispenseItem>lambdaQuery()
                    .eq(PharmacyDispenseItem::getPrescriptionNo, no));
            dispenseMapper.delete(Wrappers.<PharmacyDispense>lambdaQuery()
                    .eq(PharmacyDispense::getPrescriptionNo, no));
            reviewMapper.delete(Wrappers.<PharmacyReview>lambdaQuery()
                    .eq(PharmacyReview::getPrescriptionNo, no));
            logMapper.delete(Wrappers.<AiInvokeLog>lambdaQuery()
                    .eq(AiInvokeLog::getBizId, no));
            queueMapper.delete(Wrappers.<PharmacyQueue>lambdaQuery()
                    .eq(PharmacyQueue::getPrescriptionNo, no));
            recordMapper.delete(Wrappers.<IdempotencyRecord>lambdaQuery()
                    .in(IdempotencyRecord::getIdempotencyKey, keys));
            restoreStock(5L, originalStock5);
            restoreStock(7L, originalStock7);
        }

        assertThat(queueMapper.selectCount(Wrappers.<PharmacyQueue>lambdaQuery()
                .eq(PharmacyQueue::getPrescriptionNo, no))).isZero();
        assertThat(reviewMapper.selectCount(Wrappers.<PharmacyReview>lambdaQuery()
                .eq(PharmacyReview::getPrescriptionNo, no))).isZero();
        assertThat(dispenseMapper.selectCount(Wrappers.<PharmacyDispense>lambdaQuery()
                .eq(PharmacyDispense::getPrescriptionNo, no))).isZero();
        assertThat(recordMapper.selectCount(Wrappers.<IdempotencyRecord>lambdaQuery()
                .in(IdempotencyRecord::getIdempotencyKey, keys))).isZero();
        assertThat(drugInfoMapper.selectById(5L).getStockQuantity()).isEqualByComparingTo(originalStock5);
        assertThat(drugInfoMapper.selectById(7L).getStockQuantity()).isEqualByComparingTo(originalStock7);
    }

    private void restoreStock(long drugId, BigDecimal stock) {
        DrugInfo drug = drugInfoMapper.selectById(drugId);
        drug.setStockQuantity(stock);
        drugInfoMapper.updateById(drug);
    }

    private static PrescriptionView rx(String no, String status, String payOrderNo) {
        PrescriptionView rx = new PrescriptionView();
        rx.setPrescriptionId("IT-RX-" + no);
        rx.setPrescriptionNo(no);
        rx.setRegistrationId("1001");
        rx.setPatientId("88");
        rx.setDoctorId("10");
        rx.setDepartmentId("5");
        rx.setDiagnosis("急性咽炎");
        rx.setPharmacyStatus(status);
        rx.setPayOrderNo("WAIT_PAY".equals(status) || "DISPENSED".equals(status) ? payOrderNo : null);
        rx.setPayStatus("WAIT_PAY".equals(status) || "DISPENSED".equals(status) ? "PAID" : null);
        rx.setReviewResult("REVIEWED".equals(status) || "WAIT_PAY".equals(status)
                || "DISPENSED".equals(status) ? "PASS" : null);
        List<PrescriptionItemView> items = new ArrayList<PrescriptionItemView>();
        items.add(item("701", "5", "阿莫西林胶囊", "每次1粒，每日3次", "1", "18.50"));
        items.add(item("702", "7", "布洛芬缓释胶囊", "按需服用", "2", "16.80"));
        rx.setItems(items);
        rx.setVersion(3);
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

    private static AllergyView allergy() {
        AllergyView view = new AllergyView();
        view.setPatientId("88");
        view.setVersion(1);
        view.setAllergyStatus("HAS_ALLERGY");
        AllergyItemView item = new AllergyItemView();
        item.setAllergyId("301");
        item.setAllergyType("DRUG");
        item.setAllergenName("青霉素");
        item.setReaction("皮疹");
        item.setSeverity("MODERATE");
        item.setSourceType("STAFF_RECORDED");
        item.setStatus("CONFIRMED");
        view.setItems(new ArrayList<AllergyItemView>(List.of(item)));
        return view;
    }
}
