package com.carelink.li.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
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
import com.carelink.li.dto.ref.PrescriptionView;
import com.carelink.li.entity.PharmacyReview;
import com.carelink.li.mapper.PharmacyReviewMapper;
import com.carelink.li.port.PaymentPort;
import com.carelink.li.port.PrescriptionQueryPort;
import com.carelink.li.port.PrescriptionWritebackPort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * LI-WS-10 药师同意后向余组创建药费单（PAY-C01），回写沈组 SH-RX-07 WAIT_PAY。
 *
 * <ul>
 *   <li>只使用 SH-RX-06 处方快照的价格/数量/金额计算药费，不信前端价格；</li>
 *   <li>必须先有药师最终 PASS 决定；库存不足不建单；</li>
 *   <li>每行 sourceId=prescriptionItemId、itemType=DRUG_FEE；患者/账号由余组校验本人或有效代办；</li>
 *   <li>不建本地支付主表；回写失败时事务回滚，同一 Idempotency-Key 重试会以相同内容重调 PAY-C01 取回同一张单。</li>
 * </ul>
 */
@Service
public class PharmacyPaymentService {

    public static final String ACTION_CREATE_PAYMENT = "LI-WS-10";
    public static final String CALLER_WORKSTATION = "li-pharmacy-workstation";
    public static final String PAY_TITLE = "处方药费";

    public record PaymentFingerprint(String prescriptionNo, String payerUserId) {
    }

    private final PrescriptionQueryPort prescriptionQueryPort;
    private final PrescriptionWritebackPort prescriptionWritebackPort;
    private final PaymentPort paymentPort;
    private final DrugService drugService;
    private final PharmacyReviewMapper reviewMapper;
    private final IdempotencyService idempotencyService;

    public PharmacyPaymentService(PrescriptionQueryPort prescriptionQueryPort,
                                  PrescriptionWritebackPort prescriptionWritebackPort,
                                  PaymentPort paymentPort,
                                  DrugService drugService,
                                  PharmacyReviewMapper reviewMapper,
                                  IdempotencyService idempotencyService) {
        this.prescriptionQueryPort = prescriptionQueryPort;
        this.prescriptionWritebackPort = prescriptionWritebackPort;
        this.paymentPort = paymentPort;
        this.drugService = drugService;
        this.reviewMapper = reviewMapper;
        this.idempotencyService = idempotencyService;
    }

    @Transactional
    public PharmacyPaymentResponse createPayment(String idempotencyKey, PharmacyPaymentRequest request) {
        String prescriptionNo = PharmacyRules.requirePrescriptionNo(request == null ? null : request.prescriptionNo());
        long payerId = PharmacyRules.parseRequestId(request == null ? null : request.payerUserId(), "payerUserId");
        String payerText = String.valueOf(payerId);
        return idempotencyService.execute(CALLER_WORKSTATION, ACTION_CREATE_PAYMENT, idempotencyKey,
                new PaymentFingerprint(prescriptionNo, payerText), PharmacyPaymentResponse.class,
                () -> doCreatePayment(prescriptionNo, payerText, idempotencyKey));
    }

    private PharmacyPaymentResponse doCreatePayment(String prescriptionNo, String payerText, String idempotencyKey) {
        PrescriptionView prescription = prescriptionQueryPort.getPrescription(prescriptionNo);
        if (prescription == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "处方不存在: " + prescriptionNo);
        }
        if (prescription.getPrescriptionNo() != null && !prescriptionNo.equals(prescription.getPrescriptionNo())) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组处方响应的处方号与请求不一致");
        }
        long patientId = PharmacyRules.parseUpstreamLong(prescription.getPatientId(), "patientId");
        PharmacyRules.parseUpstreamLong(prescription.getRegistrationId(), "registrationId");

        PharmacyReview review = latestReview(prescriptionNo);
        if (review == null) {
            throw new BizException(ErrorCode.CONFLICT, "该处方尚未有药师审方决定，不能创建药费单");
        }
        if (!PharmacyReviewService.SUGGESTION_PASS.equals(review.getFinalDecision())) {
            String reason = PharmacyReviewService.SUGGESTION_REJECT.equals(review.getFinalDecision())
                    ? "药师已驳回该处方" : "药师尚未作出最终决定";
            throw new BizException(ErrorCode.CONFLICT, reason + "，不能创建药费单");
        }
        if (review.getPharmacistId() == null) {
            throw new BizException(ErrorCode.UNAVAILABLE, "审方记录缺少药师身份，不能创建药费单");
        }
        if (prescription.getReviewResult() != null
                && !PharmacyReviewService.SUGGESTION_PASS.equals(prescription.getReviewResult())) {
            throw new BizException(ErrorCode.CONFLICT, "沈组处方审方结果不是 PASS，不能创建药费单");
        }

        String pharmacyStatus = prescription.getPharmacyStatus();
        // 业务键幂等：已处于 WAIT_PAY 且有原缴费单号时直接返回原单信息，不重复建单
        if (PharmacyRules.STATUS_WAIT_PAY.equals(pharmacyStatus)
                && prescription.getPayOrderNo() != null && !prescription.getPayOrderNo().isBlank()) {
            String payStatus = prescription.getPayStatus() == null
                    ? PharmacyRules.PAY_STATUS_PENDING : prescription.getPayStatus();
            return new PharmacyPaymentResponse(prescriptionNo, prescription.getPayOrderNo(), payStatus);
        }
        if (!PharmacyRules.STATUS_REVIEWED.equals(pharmacyStatus)) {
            throw new BizException(ErrorCode.CONFLICT, "处方当前状态不允许创建药费单: " + pharmacyStatus);
        }

        List<PharmacyRules.RxItem> items = PharmacyRules.parseRxItems(prescription);
        if (items.isEmpty()) {
            throw new BizException(ErrorCode.UNPROCESSABLE, "处方没有药品明细，不能创建药费单");
        }
        BigDecimal total = PharmacyRules.totalAmount(items);

        // 库存不足不建单（只校验，不锁库存、不预扣）
        List<StockCheckRequest.Item> stockItems = new ArrayList<StockCheckRequest.Item>();
        for (PharmacyRules.RxItem item : items) {
            stockItems.add(new StockCheckRequest.Item(String.valueOf(item.drugId()), item.drugNumber()));
        }
        StockCheckResponse stock = drugService.checkStock(new StockCheckRequest(stockItems));
        if (!stock.enough()) {
            throw new BizException(ErrorCode.UNPROCESSABLE, "药品库存不足，不能创建药费单: " + describeShortages(stock));
        }

        List<PaymentCreateRequest.Item> feeItems = new ArrayList<PaymentCreateRequest.Item>();
        for (PharmacyRules.RxItem item : items) {
            feeItems.add(new PaymentCreateRequest.Item(String.valueOf(item.prescriptionItemId()),
                    PharmacyRules.ITEM_TYPE_DRUG_FEE, item.drugName(), item.drugPrice(), item.drugNumber(), item.amount()));
        }
        PaymentCreateRequest payRequest = new PaymentCreateRequest(PharmacyRules.BIZ_TYPE_PRESCRIPTION,
                prescriptionNo, payerText, String.valueOf(patientId), PAY_TITLE, total, feeItems);

        PaymentCreateResult payResult = paymentPort.createOrder(payRequest, idempotencyKey);
        if (payResult == null || payResult.payOrderNo() == null || payResult.payOrderNo().isBlank()) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组 PAY-C01 返回缺少缴费单号");
        }
        if (payResult.bizType() != null && !PharmacyRules.BIZ_TYPE_PRESCRIPTION.equals(payResult.bizType())) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组 PAY-C01 返回的业务类型与请求不一致");
        }
        if (payResult.bizOrderNo() != null && !prescriptionNo.equals(payResult.bizOrderNo())) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组 PAY-C01 返回的业务单号与请求不一致");
        }
        if (payResult.amount() != null && payResult.amount().compareTo(total) != 0) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组 PAY-C01 返回的应付金额与处方快照不一致");
        }
        String payStatus = PharmacyRules.trimToNull(payResult.status());
        if (payStatus == null) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组 PAY-C01 返回缺少缴费状态");
        }

        PharmacyStatusWriteback writeback = new PharmacyStatusWriteback(
                PharmacyRules.STATUS_WAIT_PAY, payResult.payOrderNo(), payStatus, payerText,
                String.valueOf(review.getPharmacistId()), PharmacyReviewService.SUGGESTION_PASS,
                review.getFinalRemark(), null, null, null, null, null, null, null);
        prescriptionWritebackPort.writePharmacyStatus(prescriptionNo, writeback, idempotencyKey);

        return new PharmacyPaymentResponse(prescriptionNo, payResult.payOrderNo(), payStatus);
    }

    /**
     * 读取当前缴费单的最新状态，供工作站刷新页面上的缴费状态标签。
     * <p>不修改处方、缴费单或库存；只把余组 PAY-C02 的当前事实投影给已登录药师，
     * 并核对缴费单来源业务和处方号，避免查询其他业务的缴费单。页面轮询时不会重复读取沈组处方。</p>
     */
    public PharmacyPaymentResponse getPaymentStatus(String rawPrescriptionNo, String rawPayOrderNo) {
        String prescriptionNo = PharmacyRules.requirePrescriptionNo(rawPrescriptionNo);
        String payOrderNo = PharmacyRules.requireText(rawPayOrderNo, "payOrderNo", 32);
        PaymentOrderView pay = paymentPort.getOrder(payOrderNo);
        if (pay == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "缴费单不存在: " + payOrderNo);
        }
        if (pay.payOrderNo() != null && !payOrderNo.equals(pay.payOrderNo())) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组 PAY-C02 返回的缴费单号与查询不一致");
        }
        if (!PharmacyRules.BIZ_TYPE_PRESCRIPTION.equals(pay.bizType())
                || !prescriptionNo.equals(pay.bizOrderNo())) {
            throw new BizException(ErrorCode.CONFLICT, "缴费单来源业务与处方不一致");
        }
        String payStatus = PharmacyRules.trimToNull(pay.status());
        if (payStatus == null) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组 PAY-C02 返回缺少缴费状态");
        }
        return new PharmacyPaymentResponse(prescriptionNo, payOrderNo, payStatus);
    }

    private PharmacyReview latestReview(String prescriptionNo) {
        return reviewMapper.selectOne(Wrappers.<PharmacyReview>lambdaQuery()
                .eq(PharmacyReview::getPrescriptionNo, prescriptionNo)
                .orderByDesc(PharmacyReview::getCreatedAt)
                .orderByDesc(PharmacyReview::getId)
                .last("LIMIT 1"));
    }

    private static String describeShortages(StockCheckResponse stock) {
        List<String> parts = new ArrayList<String>();
        for (ShortageItem item : stock.shortageItems()) {
            parts.add(item.drugName() + "(需 " + item.drugNumber().toPlainString()
                    + "，库存 " + item.stockQuantity().toPlainString() + ")");
        }
        return parts.isEmpty() ? "存在库存不足药品" : String.join("、", parts);
    }
}
