package com.carelink.li.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.DispenseItemView;
import com.carelink.li.dto.PaymentCloseRequest;
import com.carelink.li.dto.PaymentCloseResult;
import com.carelink.li.dto.PaymentOrderView;
import com.carelink.li.dto.PaymentRefundRequest;
import com.carelink.li.dto.PaymentRefundResult;
import com.carelink.li.dto.PharmacyDispenseRequest;
import com.carelink.li.dto.PharmacyDispenseResponse;
import com.carelink.li.dto.PharmacyStatusWriteback;
import com.carelink.li.dto.PharmacyStatusWriteback.ShortageDetail;
import com.carelink.li.dto.ref.PrescriptionView;
import com.carelink.li.entity.DrugInfo;
import com.carelink.li.entity.PharmacyDispense;
import com.carelink.li.entity.PharmacyDispenseItem;
import com.carelink.li.entity.PharmacyQueue;
import com.carelink.li.entity.PharmacyReview;
import com.carelink.li.mapper.DrugInfoMapper;
import com.carelink.li.mapper.PharmacyDispenseItemMapper;
import com.carelink.li.mapper.PharmacyDispenseMapper;
import com.carelink.li.mapper.PharmacyQueueMapper;
import com.carelink.li.mapper.PharmacyReviewMapper;
import com.carelink.li.port.PaymentPort;
import com.carelink.li.port.PrescriptionQueryPort;
import com.carelink.li.port.PrescriptionWritebackPort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * LI-WS-11 发药：确认余组已支付后，在同一个本地事务里整单检查库存、扣减、写发药记录、回写沈组 DISPENSED。
 *
 * <p>缺药分支（整单不发药、不扣库存）：</p>
 * <ul>
 *   <li>已支付：回写 RETURNED + shortages + returnReason → 调余组 PAY-C03 整单退款
 *       → 退款确认成功后再回写 REFUNDED + refundNo；退方不等于已退款，退款未确认不会写 REFUNDED；</li>
 *   <li>未支付（PENDING_PAYMENT）：回写 RETURNED + shortages → 调余组 PAY-C04 关闭未付缴费单
 *       → 关单确认后回写 CLOSED；</li>
 *   <li>同一处方只发一次：先按 prescriptionNo 查本地发药记录，存在则不再扣库存，只在沈组还不是
 *       DISPENSED 时补回写；重复请求由 Idempotency-Key 重放首次结果。</li>
 * </ul>
 */
@Service
public class PharmacyDispenseService {

    public static final String ACTION_DISPENSE = "LI-WS-11";
    private static final BigDecimal ZERO = BigDecimal.ZERO;

    public record DispenseFingerprint(String prescriptionNo, String payOrderNo, String pharmacistId) {
    }

    private final PrescriptionQueryPort prescriptionQueryPort;
    private final PrescriptionWritebackPort prescriptionWritebackPort;
    private final PaymentPort paymentPort;
    private final PharmacistQualificationService qualificationService;
    private final IdempotencyService idempotencyService;
    private final DrugInfoMapper drugInfoMapper;
    private final PharmacyReviewMapper reviewMapper;
    private final PharmacyDispenseMapper dispenseMapper;
    private final PharmacyDispenseItemMapper dispenseItemMapper;
    private final PharmacyQueueMapper queueMapper;

    public PharmacyDispenseService(PrescriptionQueryPort prescriptionQueryPort,
                                   PrescriptionWritebackPort prescriptionWritebackPort,
                                   PaymentPort paymentPort,
                                   PharmacistQualificationService qualificationService,
                                   IdempotencyService idempotencyService,
                                   DrugInfoMapper drugInfoMapper,
                                   PharmacyReviewMapper reviewMapper,
                                   PharmacyDispenseMapper dispenseMapper,
                                   PharmacyDispenseItemMapper dispenseItemMapper,
                                   PharmacyQueueMapper queueMapper) {
        this.prescriptionQueryPort = prescriptionQueryPort;
        this.prescriptionWritebackPort = prescriptionWritebackPort;
        this.paymentPort = paymentPort;
        this.qualificationService = qualificationService;
        this.idempotencyService = idempotencyService;
        this.drugInfoMapper = drugInfoMapper;
        this.reviewMapper = reviewMapper;
        this.dispenseMapper = dispenseMapper;
        this.dispenseItemMapper = dispenseItemMapper;
        this.queueMapper = queueMapper;
    }

    @Transactional
    public PharmacyDispenseResponse dispense(String idempotencyKey, PharmacyDispenseRequest request) {
        String prescriptionNo = PharmacyRules.requirePrescriptionNo(request == null ? null : request.prescriptionNo());
        String payOrderNo = PharmacyRules.requireText(request == null ? null : request.payOrderNo(), "payOrderNo", 32);
        long doctorId = PharmacistQualificationService.parseDoctorId(request == null ? null : request.pharmacistId());
        String doctorText = String.valueOf(doctorId);
        return idempotencyService.execute(doctorText, ACTION_DISPENSE, idempotencyKey,
                new DispenseFingerprint(prescriptionNo, payOrderNo, doctorText), PharmacyDispenseResponse.class,
                () -> doDispense(prescriptionNo, payOrderNo, doctorText, idempotencyKey));
    }

    private PharmacyDispenseResponse doDispense(String prescriptionNo, String payOrderNo, String doctorText,
                                                String idempotencyKey) {
        qualificationService.requireOnDutyPharmacist(doctorText);
        PrescriptionView prescription = prescriptionQueryPort.getPrescription(prescriptionNo);
        if (prescription == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "处方不存在: " + prescriptionNo);
        }
        if (prescription.getPrescriptionNo() != null && !prescriptionNo.equals(prescription.getPrescriptionNo())) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组处方响应的处方号与请求不一致");
        }
        long registrationId = PharmacyRules.parseUpstreamLong(prescription.getRegistrationId(), "registrationId");
        long patientId = PharmacyRules.parseUpstreamLong(prescription.getPatientId(), "patientId");
        String rxStatus = prescription.getPharmacyStatus();
        PharmacyQueue queue = queueMapper.selectOne(Wrappers.<PharmacyQueue>lambdaQuery()
                .eq(PharmacyQueue::getPrescriptionNo, prescriptionNo));

        // ---- 同一处方只发一次：本地已有发药记录时不再扣库存，只按需补回写 DISPENSED
        PharmacyDispense existing = dispenseMapper.selectOne(Wrappers.<PharmacyDispense>lambdaQuery()
                .eq(PharmacyDispense::getPrescriptionNo, prescriptionNo));
        if (existing != null) {
            if (!payOrderNo.equals(existing.getPayOrderNo())) {
                throw new BizException(ErrorCode.CONFLICT, "发药记录与原缴费单不一致");
            }
            List<PharmacyDispenseItem> dispenseItems = loadDispenseItems(existing.getId());
            if (!PharmacyRules.STATUS_DISPENSED.equals(rxStatus)) {
                PharmacyStatusWriteback writeback = buildDispensedWriteback(existing.getPrescriptionNo(),
                        existing.getPayOrderNo(), existing.getPayStatus(),
                        existing.getPharmacistId() == null ? doctorText : String.valueOf(existing.getPharmacistId()),
                        null, existing.getDispensedAt(), queue, null);
                prescriptionWritebackPort.writePharmacyStatus(prescriptionNo, writeback, idempotencyKey);
            }
            markQueueDone(queue, Instant.now());
            return toDispensedResponse(existing, dispenseItems);
        }

        // ---- 药师最终决定必须是 PASS，处方状态必须是 WAIT_PAY
        PharmacyReview review = latestReview(prescriptionNo);
        if (review == null || !PharmacyReviewService.SUGGESTION_PASS.equals(review.getFinalDecision())) {
            String reason = review != null && PharmacyReviewService.SUGGESTION_REJECT.equals(review.getFinalDecision())
                    ? "药师已驳回该处方" : "药师尚未同意该处方";
            throw new BizException(ErrorCode.CONFLICT, reason + "，不能发药");
        }
        if (prescription.getReviewResult() != null
                && !PharmacyReviewService.SUGGESTION_PASS.equals(prescription.getReviewResult())) {
            throw new BizException(ErrorCode.CONFLICT, "沈组处方审方结果不是 PASS，不能发药");
        }
        if (!PharmacyRules.STATUS_WAIT_PAY.equals(rxStatus)) {
            throw new BizException(ErrorCode.CONFLICT, "处方当前状态不允许发药: " + rxStatus);
        }
        if (prescription.getPayOrderNo() != null && !prescription.getPayOrderNo().isBlank()
                && !prescription.getPayOrderNo().equals(payOrderNo)) {
            throw new BizException(ErrorCode.CONFLICT, "缴费单号与处方记录的缴费单号不一致");
        }
        List<PharmacyRules.RxItem> items = PharmacyRules.parseRxItems(prescription);
        if (items.isEmpty()) {
            throw new BizException(ErrorCode.UNPROCESSABLE, "处方没有药品明细，不能发药");
        }
        BigDecimal total = PharmacyRules.totalAmount(items);

        // ---- PAY-C02 核验来源业务、单号、患者、应付、实付、已退、状态
        PaymentOrderView pay = paymentPort.getOrder(payOrderNo);
        if (pay == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "缴费单不存在: " + payOrderNo);
        }
        if (pay.payOrderNo() != null && !payOrderNo.equals(pay.payOrderNo())) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组 PAY-C02 返回的缴费单号与查询不一致");
        }
        if (!PharmacyRules.BIZ_TYPE_PRESCRIPTION.equals(pay.bizType())
                || !prescriptionNo.equals(pay.bizOrderNo())) {
            throw new BizException(ErrorCode.CONFLICT, "缴费单来源业务与处方不一致，不能发药");
        }
        if (!PharmacyRules.sameId(pay.patientId(), String.valueOf(patientId))) {
            throw new BizException(ErrorCode.CONFLICT, "缴费单患者与处方患者不一致，不能发药");
        }
        if (pay.amount() == null || pay.amount().compareTo(total) != 0) {
            throw new BizException(ErrorCode.CONFLICT, "缴费单应付金额与处方快照不一致，不能发药");
        }

        String payStatus = pay.status();
        if (PharmacyRules.PAY_STATUS_PAID.equals(payStatus)) {
            if (pay.paidAmount() == null || pay.paidAmount().compareTo(total) < 0) {
                throw new BizException(ErrorCode.CONFLICT, "缴费单实付金额不足，不能发药");
            }
            if (pay.refundedAmount() != null && pay.refundedAmount().compareTo(ZERO) > 0) {
                throw new BizException(ErrorCode.CONFLICT, "缴费单已退款，不能发药");
            }
            return dispensePaid(prescriptionNo, payOrderNo, doctorText, registrationId, patientId,
                    review, items, pay, queue, idempotencyKey);
        }
        if (PharmacyRules.PAY_STATUS_PENDING.equals(payStatus)) {
            // 未支付：库存够则拒绝发药；缺药则退回并关闭未付单（PAY-C04）
            Map<Long, DrugInfo> locked = lockEnabledDrugs(items);
            List<ShortageDetail> shortages = computeShortages(items, locked);
            if (shortages.isEmpty()) {
                throw new BizException(ErrorCode.CONFLICT, "缴费单尚未支付，不能发药");
            }
            return returnAndCloseUnpaid(prescriptionNo, payOrderNo, doctorText, review, items, pay, queue,
                    shortages, idempotencyKey);
        }
        throw new BizException(ErrorCode.CONFLICT, "缴费单状态不允许发药: " + payStatus);
    }

    // ------------------------------------------------------------------ paid & enough stock

    private PharmacyDispenseResponse dispensePaid(String prescriptionNo, String payOrderNo, String doctorText,
                                                 long registrationId, long patientId, PharmacyReview review,
                                                 List<PharmacyRules.RxItem> items, PaymentOrderView pay,
                                                 PharmacyQueue queue, String idempotencyKey) {
        // 同一本地事务：锁药品行（按 id 升序避免死锁）→ 整单复核库存 → 全够才扣减
        Map<Long, DrugInfo> locked = lockEnabledDrugs(items);
        List<ShortageDetail> shortages = computeShortages(items, locked);
        if (!shortages.isEmpty()) {
            return returnAndRefundPaid(prescriptionNo, payOrderNo, doctorText, review, items, pay, queue,
                    shortages, idempotencyKey);
        }

        Instant now = Instant.now();
        PharmacyDispense dispense = new PharmacyDispense();
        dispense.setPrescriptionNo(prescriptionNo);
        dispense.setRegistrationId(registrationId);
        dispense.setPatientId(patientId);
        dispense.setPayOrderNo(payOrderNo);
        dispense.setPayStatus(PharmacyRules.PAY_STATUS_PAID);
        dispense.setPharmacistId(Long.valueOf(doctorText));
        dispense.setDispensedAt(now);
        dispense.setStockDeducted(Boolean.TRUE);
        dispense.setCreatedAt(now);
        dispense.setUpdatedAt(now);
        dispenseMapper.insert(dispense);

        Map<Long, BigDecimal> remaining = new HashMap<Long, BigDecimal>();
        for (Map.Entry<Long, DrugInfo> entry : locked.entrySet()) {
            remaining.put(entry.getKey(), stockOf(entry.getValue()));
        }
        List<DispenseItemView> itemViews = new ArrayList<DispenseItemView>();
        for (PharmacyRules.RxItem item : items) {
            BigDecimal before = remaining.get(item.drugId());
            BigDecimal after = before.subtract(item.drugNumber());
            remaining.put(item.drugId(), after);
            PharmacyDispenseItem dispenseItem = new PharmacyDispenseItem();
            dispenseItem.setDispenseId(dispense.getId());
            dispenseItem.setPrescriptionNo(prescriptionNo);
            dispenseItem.setPrescriptionItemId(item.prescriptionItemId());
            dispenseItem.setDrugId(item.drugId());
            dispenseItem.setDrugName(item.drugName());
            dispenseItem.setQuantity(item.drugNumber());
            dispenseItem.setStockBefore(before);
            dispenseItem.setStockAfter(after);
            dispenseItem.setCreatedAt(now);
            dispenseItemMapper.insert(dispenseItem);
            itemViews.add(new DispenseItemView(String.valueOf(item.prescriptionItemId()),
                    String.valueOf(item.drugId()), item.drugName(), item.drugNumber(), before, after));
        }
        for (Map.Entry<Long, BigDecimal> entry : remaining.entrySet()) {
            DrugInfo drug = locked.get(entry.getKey());
            drug.setStockQuantity(entry.getValue());
            drug.setUpdatedAt(now);
            drugInfoMapper.updateById(drug);
        }

        PharmacyStatusWriteback writeback = buildDispensedWriteback(prescriptionNo, payOrderNo,
                PharmacyRules.PAY_STATUS_PAID, doctorText, review.getFinalRemark(), now, queue, pay.transactionNo());
        prescriptionWritebackPort.writePharmacyStatus(prescriptionNo, writeback, idempotencyKey);
        markQueueDone(queue, now);

        return new PharmacyDispenseResponse(prescriptionNo, PharmacyRules.STATUS_DISPENSED,
                PharmacyRules.PAY_STATUS_PAID, payOrderNo,
                dispense.getId() == null ? null : String.valueOf(dispense.getId()), now, doctorText,
                itemViews, List.of(), null, null);
    }

    private PharmacyStatusWriteback buildDispensedWriteback(String prescriptionNo, String payOrderNo, String payStatus,
                                                            String pharmacistId, String reviewRemark,
                                                            Instant dispensedAt, PharmacyQueue queue,
                                                            String transactionNo) {
        return new PharmacyStatusWriteback(PharmacyRules.STATUS_DISPENSED, payOrderNo, payStatus, null,
                pharmacistId, PharmacyReviewService.SUGGESTION_PASS, reviewRemark, null,
                queue == null ? null : queue.getCheckInTime(), queue == null ? null : queue.getCallTime(),
                dispensedAt, null, transactionNo, null);
    }

    // ------------------------------------------------------------------ shortage: paid -> refund (PAY-C03)

    private PharmacyDispenseResponse returnAndRefundPaid(String prescriptionNo, String payOrderNo, String doctorText,
                                                          PharmacyReview review, List<PharmacyRules.RxItem> items,
                                                          PaymentOrderView pay, PharmacyQueue queue,
                                                          List<ShortageDetail> shortages, String idempotencyKey) {
        String returnReason = buildReturnReason(items, shortages);
        Instant now = Instant.now();
        // 1) 先标记退方 RETURNED（退方不等于已退款）
        PharmacyStatusWriteback returned = new PharmacyStatusWriteback(PharmacyRules.STATUS_RETURNED,
                payOrderNo, PharmacyRules.PAY_STATUS_PAID, null, doctorText,
                PharmacyReviewService.SUGGESTION_PASS, review.getFinalRemark(), returnReason,
                queue == null ? null : queue.getCheckInTime(), queue == null ? null : queue.getCallTime(),
                null, null, pay.transactionNo(), shortages);
        prescriptionWritebackPort.writePharmacyStatus(prescriptionNo, returned, idempotencyKey);

        // 2) 已付款：PAY-C03 整单退款，只有拿到成功结果才继续
        PaymentRefundResult refund = paymentPort.refund(new PaymentRefundRequest(payOrderNo,
                PharmacyRules.BIZ_TYPE_PRESCRIPTION, prescriptionNo, PharmacyRules.REASON_OUT_OF_STOCK,
                returnReason), idempotencyKey);
        if (refund == null || !"SUCCESS".equals(refund.status())
                || refund.refundNo() == null || refund.refundNo().isBlank()) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组 PAY-C03 退款未返回成功结果，处方保持 RETURNED 待核实");
        }
        if (refund.payOrderNo() != null && !payOrderNo.equals(refund.payOrderNo())) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组 PAY-C03 返回的缴费单号与请求不一致");
        }
        if (refund.refundAmount() != null && pay.paidAmount() != null
                && refund.refundAmount().compareTo(pay.paidAmount()) != 0) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组 PAY-C03 退款金额不是整单实付金额");
        }

        // 3) 退款确认成功后再回写 REFUNDED + refundNo
        PharmacyStatusWriteback refunded = new PharmacyStatusWriteback(PharmacyRules.STATUS_REFUNDED,
                payOrderNo, PharmacyRules.STATUS_REFUNDED, null, doctorText,
                PharmacyReviewService.SUGGESTION_PASS, review.getFinalRemark(), returnReason,
                queue == null ? null : queue.getCheckInTime(), queue == null ? null : queue.getCallTime(),
                null, refund.refundNo(), pay.transactionNo(), shortages);
        prescriptionWritebackPort.writePharmacyStatus(prescriptionNo, refunded, idempotencyKey);
        markQueueDone(queue, now);

        return new PharmacyDispenseResponse(prescriptionNo, PharmacyRules.STATUS_RETURNED,
                PharmacyRules.STATUS_REFUNDED, payOrderNo, null, null, doctorText,
                List.of(), shortages, refund.refundNo(), returnReason);
    }

    // ------------------------------------------------------------------ shortage: unpaid -> close (PAY-C04)

    private PharmacyDispenseResponse returnAndCloseUnpaid(String prescriptionNo, String payOrderNo, String doctorText,
                                                           PharmacyReview review, List<PharmacyRules.RxItem> items,
                                                           PaymentOrderView pay, PharmacyQueue queue,
                                                           List<ShortageDetail> shortages, String idempotencyKey) {
        String returnReason = buildReturnReason(items, shortages);
        Instant now = Instant.now();
        PharmacyStatusWriteback returned = new PharmacyStatusWriteback(PharmacyRules.STATUS_RETURNED,
                payOrderNo, PharmacyRules.PAY_STATUS_PENDING, null, doctorText,
                PharmacyReviewService.SUGGESTION_PASS, review.getFinalRemark(), returnReason,
                queue == null ? null : queue.getCheckInTime(), queue == null ? null : queue.getCallTime(),
                null, null, pay.transactionNo(), shortages);
        prescriptionWritebackPort.writePharmacyStatus(prescriptionNo, returned, idempotencyKey);

        PaymentCloseResult close = paymentPort.closeOrder(new PaymentCloseRequest(
                payOrderNo, PharmacyRules.BIZ_TYPE_PRESCRIPTION, prescriptionNo,
                PharmacyRules.REASON_OUT_OF_STOCK), idempotencyKey);
        if (close == null || !PharmacyRules.STATUS_CLOSED.equals(close.status())) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组 PAY-C04 关单未返回成功结果，处方保持 RETURNED 待核实");
        }
        if (close.payOrderNo() != null && !payOrderNo.equals(close.payOrderNo())) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组 PAY-C04 返回的缴费单号与请求不一致");
        }

        PharmacyStatusWriteback closed = new PharmacyStatusWriteback(PharmacyRules.STATUS_CLOSED,
                payOrderNo, PharmacyRules.STATUS_CLOSED, null, doctorText,
                PharmacyReviewService.SUGGESTION_PASS, review.getFinalRemark(), returnReason,
                queue == null ? null : queue.getCheckInTime(), queue == null ? null : queue.getCallTime(),
                null, null, pay.transactionNo(), shortages);
        prescriptionWritebackPort.writePharmacyStatus(prescriptionNo, closed, idempotencyKey);
        markQueueDone(queue, now);

        return new PharmacyDispenseResponse(prescriptionNo, PharmacyRules.STATUS_RETURNED,
                PharmacyRules.STATUS_CLOSED, payOrderNo, null, null, doctorText,
                List.of(), shortages, null, returnReason);
    }

    // ------------------------------------------------------------------ stock helpers

    /** 按 drugId 升序加行锁，避免并发扣减超卖与交叉死锁。 */
    private Map<Long, DrugInfo> lockEnabledDrugs(List<PharmacyRules.RxItem> items) {
        Set<Long> ids = new HashSet<Long>();
        for (PharmacyRules.RxItem item : items) {
            ids.add(item.drugId());
        }
        List<Long> sorted = new ArrayList<Long>(ids);
        sorted.sort(Long::compareTo);
        List<DrugInfo> drugs = drugInfoMapper.selectList(Wrappers.<DrugInfo>lambdaQuery()
                .in(DrugInfo::getId, sorted)
                .orderByAsc(DrugInfo::getId)
                .last("FOR UPDATE"));
        Map<Long, DrugInfo> byId = new HashMap<Long, DrugInfo>();
        if (drugs != null) {
            for (DrugInfo drug : drugs) {
                if (drug != null && drug.getId() != null) {
                    byId.put(drug.getId(), drug);
                }
            }
        }
        return byId;
    }

    private static BigDecimal stockOf(DrugInfo drug) {
        if (drug == null || !Boolean.TRUE.equals(drug.getEnabled())) {
            return ZERO;
        }
        return drug.getStockQuantity() == null ? ZERO : drug.getStockQuantity();
    }

    /**
     * 同一 drugId 在多条处方行出现时按总量校验；任一药品总量不足即整单缺药。
     * shortages 每条处方行都报该药品的合计所需量与当前库存。
     */
    private static List<ShortageDetail> computeShortages(List<PharmacyRules.RxItem> items,
                                                         Map<Long, DrugInfo> locked) {
        Map<Long, BigDecimal> required = new LinkedHashMap<Long, BigDecimal>();
        for (PharmacyRules.RxItem item : items) {
            required.merge(item.drugId(), item.drugNumber(), BigDecimal::add);
        }
        Set<Long> shortDrugs = new HashSet<Long>();
        for (Map.Entry<Long, BigDecimal> entry : required.entrySet()) {
            if (stockOf(locked.get(entry.getKey())).compareTo(entry.getValue()) < 0) {
                shortDrugs.add(entry.getKey());
            }
        }
        List<ShortageDetail> shortages = new ArrayList<ShortageDetail>();
        if (shortDrugs.isEmpty()) {
            return shortages;
        }
        for (PharmacyRules.RxItem item : items) {
            if (shortDrugs.contains(item.drugId())) {
                shortages.add(new ShortageDetail(String.valueOf(item.prescriptionItemId()),
                        String.valueOf(item.drugId()), required.get(item.drugId()),
                        stockOf(locked.get(item.drugId()))));
            }
        }
        return shortages;
    }

    private static String buildReturnReason(List<PharmacyRules.RxItem> items, List<ShortageDetail> shortages) {
        Map<String, String> nameByDrug = new HashMap<String, String>();
        for (PharmacyRules.RxItem item : items) {
            nameByDrug.putIfAbsent(String.valueOf(item.drugId()), item.drugName());
        }
        List<String> parts = new ArrayList<String>();
        Set<String> seen = new HashSet<String>();
        for (ShortageDetail shortage : shortages) {
            if (seen.add(shortage.drugId())) {
                String name = nameByDrug.getOrDefault(shortage.drugId(), shortage.drugId());
                parts.add(name + "(需 " + shortage.requiredQuantity().toPlainString()
                        + "，库存 " + shortage.stockQuantity().toPlainString() + ")");
            }
        }
        return PharmacyRules.truncate("药品库存不足，处方退回：" + String.join("、", parts), 500);
    }

    // ------------------------------------------------------------------ misc helpers

    private List<PharmacyDispenseItem> loadDispenseItems(Long dispenseId) {
        return dispenseItemMapper.selectList(Wrappers.<PharmacyDispenseItem>lambdaQuery()
                .eq(PharmacyDispenseItem::getDispenseId, dispenseId)
                .orderByAsc(PharmacyDispenseItem::getId));
    }

    private PharmacyReview latestReview(String prescriptionNo) {
        return reviewMapper.selectOne(Wrappers.<PharmacyReview>lambdaQuery()
                .eq(PharmacyReview::getPrescriptionNo, prescriptionNo)
                .orderByDesc(PharmacyReview::getCreatedAt)
                .orderByDesc(PharmacyReview::getId)
                .last("LIMIT 1"));
    }

    private void markQueueDone(PharmacyQueue queue, Instant now) {
        if (queue != null && !PharmacyQueueService.STATE_DONE.equals(queue.getQueueState())) {
            queue.setQueueState(PharmacyQueueService.STATE_DONE);
            queue.setFinishTime(now);
            queue.setUpdatedAt(now);
            queueMapper.updateById(queue);
        }
    }

    private static PharmacyDispenseResponse toDispensedResponse(PharmacyDispense dispense,
                                                                List<PharmacyDispenseItem> items) {
        List<DispenseItemView> views = new ArrayList<DispenseItemView>();
        for (PharmacyDispenseItem item : items) {
            views.add(new DispenseItemView(String.valueOf(item.getPrescriptionItemId()),
                    String.valueOf(item.getDrugId()), item.getDrugName(), item.getQuantity(),
                    item.getStockBefore(), item.getStockAfter()));
        }
        return new PharmacyDispenseResponse(dispense.getPrescriptionNo(), PharmacyRules.STATUS_DISPENSED,
                dispense.getPayStatus(), dispense.getPayOrderNo(),
                dispense.getId() == null ? null : String.valueOf(dispense.getId()), dispense.getDispensedAt(),
                dispense.getPharmacistId() == null ? null : String.valueOf(dispense.getPharmacistId()),
                views, List.of(), null, null);
    }
}
