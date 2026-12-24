package com.carelink.li.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.AiReviewRequest;
import com.carelink.li.dto.AiReviewResponse;
import com.carelink.li.dto.InteractionCheckRequest;
import com.carelink.li.dto.InteractionCheckResponse;
import com.carelink.li.dto.InteractionItem;
import com.carelink.li.dto.PharmacyReviewAiAdvice;
import com.carelink.li.dto.PharmacyReviewAiInput;
import com.carelink.li.dto.PharmacyReviewAiRequest;
import com.carelink.li.dto.PharmacyStatusWriteback;
import com.carelink.li.dto.ReviewDecisionRequest;
import com.carelink.li.dto.ReviewDecisionResponse;
import com.carelink.li.dto.ref.AllergyView;
import com.carelink.li.dto.ref.PrescriptionView;
import com.carelink.li.entity.AiInvokeLog;
import com.carelink.li.entity.PharmacyQueue;
import com.carelink.li.entity.PharmacyReview;
import com.carelink.li.mapper.AiInvokeLogMapper;
import com.carelink.li.mapper.PharmacyQueueMapper;
import com.carelink.li.mapper.PharmacyReviewMapper;
import com.carelink.li.port.AllergyQueryPort;
import com.carelink.li.port.PharmacyReviewAiPort;
import com.carelink.li.port.PrescriptionQueryPort;
import com.carelink.li.port.PrescriptionWritebackPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 药房审方：LI-WS-08 生成 AI 审方意见（建议）、LI-WS-09 药师最终决定。
 *
 * <p>硬规则：</p>
 * <ul>
 *   <li>AI 只给建议，不能写 final_decision、不能改处方/收费/库存；</li>
 *   <li>SH-EMR-01 过敏史读取失败必须记为未获取（allergy_status=null），不能当作无过敏；</li>
 *   <li>诊断缺失、过敏状态 UNKNOWN/未获取、相互作用知识未完全覆盖等前置信息不足时不调用 AI，直接 UNCHECKED；</li>
 *   <li>AI 调用失败或输出不在 {PASS,REJECT,UNCHECKED} 白名单内也降级为 UNCHECKED，绝不是 PASS；</li>
 *   <li>最终决定只由在岗且通过资格校验的药师写入；PASS → SH-RX-07 REVIEWED，REJECT → SH-RX-07 REJECTED + 原因。</li>
 * </ul>
 */
@Service
public class PharmacyReviewService {

    public static final String ACTION_AI_REVIEW = "LI-WS-08";
    public static final String ACTION_DECISION = "LI-WS-09";
    public static final String CALLER_WORKSTATION = "li-pharmacy-workstation";

    public static final String SUGGESTION_PASS = "PASS";
    public static final String SUGGESTION_REJECT = "REJECT";
    public static final String SUGGESTION_UNCHECKED = "UNCHECKED";
    public static final String ALLERGY_HAS_ALLERGY = "HAS_ALLERGY";
    public static final String ALLERGY_NONE_KNOWN = "NONE_KNOWN";
    public static final String ALLERGY_UNKNOWN = "UNKNOWN";

    private static final Set<String> REVIEWABLE_STATUSES = Set.of(PharmacyRules.STATUS_CHECKED_IN, PharmacyRules.STATUS_CALLED);
    private static final Set<String> VALID_AI_SUGGESTIONS = Set.of(SUGGESTION_PASS, SUGGESTION_REJECT, SUGGESTION_UNCHECKED);
    private static final int MAX_AI_REMARK_LENGTH = 1000;

    public record AiReviewFingerprint(String prescriptionNo) {
    }

    public record DecisionFingerprint(String prescriptionNo, String pharmacistId, String finalDecision,
                                      String finalRemark) {
    }

    private final PrescriptionQueryPort prescriptionQueryPort;
    private final PrescriptionWritebackPort prescriptionWritebackPort;
    private final AllergyQueryPort allergyQueryPort;
    private final PharmacyReviewAiPort pharmacyReviewAiPort;
    private final DrugService drugService;
    private final PharmacyReviewMapper reviewMapper;
    private final AiInvokeLogMapper aiInvokeLogMapper;
    private final PharmacistQualificationService qualificationService;
    private final IdempotencyService idempotencyService;
    private final PharmacyQueueMapper queueMapper;
    private final ObjectMapper objectMapper;

    public PharmacyReviewService(PrescriptionQueryPort prescriptionQueryPort,
                                 PrescriptionWritebackPort prescriptionWritebackPort,
                                 AllergyQueryPort allergyQueryPort,
                                 PharmacyReviewAiPort pharmacyReviewAiPort,
                                 DrugService drugService,
                                 PharmacyReviewMapper reviewMapper,
                                 AiInvokeLogMapper aiInvokeLogMapper,
                                 PharmacistQualificationService qualificationService,
                                 IdempotencyService idempotencyService,
                                 PharmacyQueueMapper queueMapper,
                                 ObjectMapper objectMapper) {
        this.prescriptionQueryPort = prescriptionQueryPort;
        this.prescriptionWritebackPort = prescriptionWritebackPort;
        this.allergyQueryPort = allergyQueryPort;
        this.pharmacyReviewAiPort = pharmacyReviewAiPort;
        this.drugService = drugService;
        this.reviewMapper = reviewMapper;
        this.aiInvokeLogMapper = aiInvokeLogMapper;
        this.qualificationService = qualificationService;
        this.idempotencyService = idempotencyService;
        this.queueMapper = queueMapper;
        this.objectMapper = objectMapper;
    }

    // ------------------------------------------------------------------ LI-WS-08

    @Transactional
    public AiReviewResponse generateAiReview(String idempotencyKey, AiReviewRequest request) {
        String prescriptionNo = PharmacyRules.requirePrescriptionNo(request == null ? null : request.prescriptionNo());
        return idempotencyService.execute(CALLER_WORKSTATION, ACTION_AI_REVIEW, idempotencyKey,
                new AiReviewFingerprint(prescriptionNo), AiReviewResponse.class,
                () -> doGenerateAiReview(prescriptionNo));
    }

    private AiReviewResponse doGenerateAiReview(String prescriptionNo) {
        PrescriptionView prescription = requirePrescription(prescriptionNo);
        String pharmacyStatus = prescription.getPharmacyStatus();
        if (pharmacyStatus == null || !REVIEWABLE_STATUSES.contains(pharmacyStatus)) {
            throw new BizException(ErrorCode.CONFLICT, "处方当前状态不允许 AI 审方: " + pharmacyStatus);
        }
        long registrationId = PharmacyRules.parseUpstreamLong(prescription.getRegistrationId(), "registrationId");
        long patientId = PharmacyRules.parseUpstreamLong(prescription.getPatientId(), "patientId");
        String registrationText = String.valueOf(registrationId);
        String patientText = String.valueOf(patientId);
        List<PharmacyRules.RxItem> items = PharmacyRules.parseRxItems(prescription);

        List<String> warnings = new ArrayList<String>();
        boolean insufficient = false;

        // 1) 过敏史：失败/为空/UNKNOWN 都不能当作无过敏
        boolean allergyFetched = false;
        String allergyStatus = null;
        AllergyView allergyView = null;
        try {
            allergyView = allergyQueryPort.getAllergies(patientText, registrationText,
                    PharmacyRules.ALLERGY_PURPOSE_PHARMACY_REVIEW);
            if (allergyView == null) {
                warnings.add("沈组过敏史返回为空，视为未获取");
            } else {
                allergyFetched = true;
                allergyStatus = PharmacyRules.trimToNull(allergyView.getAllergyStatus());
            }
        } catch (BizException e) {
            warnings.add("过敏史未获取: " + e.getMessage());
        }
        if (!allergyFetched) {
            insufficient = true;
        } else if (!ALLERGY_HAS_ALLERGY.equals(allergyStatus) && !ALLERGY_NONE_KNOWN.equals(allergyStatus)) {
            warnings.add("过敏状态为 " + allergyStatus + "，不能据此得出安全结论");
            insufficient = true;
        }

        // 2) 相互作用校验（复用 LI-DRUG-04）：知识未完全覆盖视为信息不足
        boolean interactionUnchecked = true;
        List<InteractionItem> interactions = List.of();
        if (items.isEmpty()) {
            warnings.add("处方没有药品明细");
            insufficient = true;
        } else {
            LinkedHashSet<String> drugIds = new LinkedHashSet<String>();
            for (PharmacyRules.RxItem item : items) {
                drugIds.add(String.valueOf(item.drugId()));
            }
            try {
                InteractionCheckResponse interactionResult = drugService.checkInteractions(
                        new InteractionCheckRequest(new ArrayList<String>(drugIds)));
                interactionUnchecked = interactionResult.unchecked();
                interactions = interactionResult.interactions();
                if (interactionUnchecked) {
                    warnings.add("相互作用知识未完全覆盖（" + interactionResult.uncheckedPairs().size()
                            + " 对药对未校验），不能视为无相互作用");
                    insufficient = true;
                }
            } catch (BizException e) {
                warnings.add("相互作用校验失败: " + e.getMessage());
                interactionUnchecked = true;
                insufficient = true;
            }
        }

        // 3) 诊断摘要
        String diagnosis = PharmacyRules.trimToNull(prescription.getDiagnosis());
        if (diagnosis == null) {
            warnings.add("处方诊断摘要缺失");
            insufficient = true;
        }

        // 4) 组装脱敏输入（不含姓名/证件/账号/密钥）。字段按余组 PHARMACY_REVIEW 联调答复。
        List<PharmacyReviewAiInput.Item> inputItems = new ArrayList<PharmacyReviewAiInput.Item>();
        for (PharmacyRules.RxItem item : items) {
            inputItems.add(new PharmacyReviewAiInput.Item(item.drugName(),
                    PharmacyRules.trimToNull(item.drugUsage()), null, null));
        }
        List<String> diagnoses = diagnosis == null ? List.of() : List.of(diagnosis);
        String allergyText = allergyFetched ? DiagnosisAdviceService.allergyText(allergyView, allergyStatus) : null;
        List<String> interactionTexts = null;
        if (!interactionUnchecked) {
            interactionTexts = new ArrayList<String>();
            for (InteractionItem interaction : interactions) {
                if (interaction == null) {
                    continue;
                }
                String text = PharmacyRules.trimToNull(interaction.description());
                if (text == null) {
                    text = interaction.drugNameA() + "与" + interaction.drugNameB() + "存在相互作用";
                } else {
                    text = interaction.drugNameA() + "与" + interaction.drugNameB() + "：" + text;
                }
                interactionTexts.add(text);
            }
        }
        PharmacyReviewAiInput aiInput = new PharmacyReviewAiInput(inputItems, diagnoses, allergyText, interactionTexts);

        // 5) 调 AI 或按信息不足直接降级 UNCHECKED
        String suggestion;
        String remark;
        List<String> finalWarnings = new ArrayList<String>(warnings);
        boolean aiCalled = false;
        boolean aiSuccess = false;
        String aiError = null;
        String requestId = null;
        PharmacyReviewAiAdvice advice = null;

        if (insufficient) {
            suggestion = SUGGESTION_UNCHECKED;
            remark = "审方所需信息不足：" + String.join("；", warnings);
            aiError = PharmacyRules.truncate("审方前置信息不足，未调用 AI：" + String.join("；", warnings), 500);
        } else {
            aiCalled = true;
            requestId = UUID.randomUUID().toString();
            try {
                advice = pharmacyReviewAiPort.analyze(new PharmacyReviewAiRequest(requestId,
                        PharmacyRules.AI_SCENE_PHARMACY_REVIEW, PharmacyRules.AI_SCHEMA_VERSION, aiInput));
            } catch (BizException e) {
                aiError = e.getMessage();
            }
            if (advice == null && aiError == null) {
                aiError = "AI 审方返回为空";
            }
            if (advice != null && aiError == null) {
                String candidate = advice.aiSuggestion();
                String candidateRemark = PharmacyRules.trimToNull(advice.aiRemark());
                if (candidate == null || !VALID_AI_SUGGESTIONS.contains(candidate)) {
                    aiError = "AI 输出 aiSuggestion 不合法: " + candidate;
                } else if (candidateRemark == null) {
                    aiError = "AI 输出缺少 aiRemark";
                } else {
                    aiSuccess = true;
                    if (advice.warnings() != null) {
                        for (String warning : advice.warnings()) {
                            String text = PharmacyRules.trimToNull(warning);
                            if (text != null && !finalWarnings.contains(text)) {
                                finalWarnings.add(text);
                            }
                        }
                    }
                }
            }
            if (aiSuccess) {
                suggestion = advice.aiSuggestion();
                remark = advice.aiRemark().strip();
            } else {
                suggestion = SUGGESTION_UNCHECKED;
                remark = "AI 审方失败或输出不合规，未能给出建议：" + aiError;
                finalWarnings.add("AI 审方失败: " + aiError);
            }
        }
        remark = PharmacyRules.truncate(remark, MAX_AI_REMARK_LENGTH);

        // 6) 写 pharmacy_review（只写 AI 意见，final_* 与 pharmacist_id 保持为空）与 ai_invoke_log
        Instant now = Instant.now();
        PharmacyReview review = new PharmacyReview();
        review.setPrescriptionNo(prescriptionNo);
        review.setRegistrationId(registrationId);
        review.setPatientId(patientId);
        review.setPharmacistId(null);
        review.setAiSuggestion(suggestion);
        review.setAiRemark(remark);
        review.setAllergyStatus(allergyFetched ? allergyStatus : null);
        review.setFinalDecision(null);
        review.setFinalRemark(null);
        review.setReviewedAt(null);
        review.setCreatedAt(now);
        review.setUpdatedAt(now);
        reviewMapper.insert(review);

        PharmacyReviewAiAdvice loggedAdvice = new PharmacyReviewAiAdvice(suggestion, remark, finalWarnings);
        AiInvokeLog invokeLog = new AiInvokeLog();
        invokeLog.setScene(PharmacyRules.AI_SCENE_PHARMACY_REVIEW);
        invokeLog.setBizId(prescriptionNo);
        invokeLog.setRequestId(aiCalled ? requestId : null);
        invokeLog.setRegistrationId(registrationId);
        invokeLog.setPatientId(patientId);
        invokeLog.setRequestSummary(toJson(aiInput));
        invokeLog.setResponseSummary(toJson(loggedAdvice));
        invokeLog.setSuccess(aiSuccess);
        invokeLog.setErrorMessage(PharmacyRules.truncate(aiError, 500));
        invokeLog.setCreatedAt(now);
        aiInvokeLogMapper.insert(invokeLog);

        return new AiReviewResponse(review.getId() == null ? null : String.valueOf(review.getId()),
                prescriptionNo, registrationText, patientText, suggestion, remark, finalWarnings,
                allergyFetched ? allergyStatus : null, allergyFetched, interactionUnchecked);
    }

    // ------------------------------------------------------------------ LI-WS-09

    @Transactional
    public ReviewDecisionResponse decide(String idempotencyKey, ReviewDecisionRequest request) {
        String prescriptionNo = PharmacyRules.requirePrescriptionNo(request == null ? null : request.prescriptionNo());
        long doctorId = PharmacistQualificationService.parseDoctorId(
                request == null ? null : request.pharmacistId());
        String finalDecision = request == null ? null : request.finalDecision();
        if (!SUGGESTION_PASS.equals(finalDecision) && !SUGGESTION_REJECT.equals(finalDecision)) {
            throw new BizException(ErrorCode.INVALID, "finalDecision 只能为 PASS 或 REJECT");
        }
        String finalRemark = PharmacyRules.trimToNull(request.finalRemark());
        if (finalRemark != null && finalRemark.length() > PharmacyRules.MAX_REMARK_LENGTH) {
            throw new BizException(ErrorCode.INVALID, "finalRemark 长度不能超过 " + PharmacyRules.MAX_REMARK_LENGTH);
        }
        if (SUGGESTION_REJECT.equals(finalDecision) && finalRemark == null) {
            throw new BizException(ErrorCode.INVALID, "REJECT 必须填写 finalRemark 作为驳回原因");
        }
        String doctorText = String.valueOf(doctorId);
        DecisionFingerprint fingerprint = new DecisionFingerprint(prescriptionNo, doctorText, finalDecision,
                finalRemark == null ? "" : finalRemark);
        return idempotencyService.execute(doctorText, ACTION_DECISION, idempotencyKey, fingerprint,
                ReviewDecisionResponse.class,
                () -> doDecide(prescriptionNo, doctorText, finalDecision, finalRemark, idempotencyKey));
    }

    private ReviewDecisionResponse doDecide(String prescriptionNo, String doctorText, String finalDecision,
                                            String finalRemark, String idempotencyKey) {
        qualificationService.requireOnDutyPharmacist(doctorText);
        PrescriptionView prescription = requirePrescription(prescriptionNo);
        String pharmacyStatus = prescription.getPharmacyStatus();
        if (pharmacyStatus == null
                || !(PharmacyRules.STATUS_CHECKED_IN.equals(pharmacyStatus)
                || PharmacyRules.STATUS_CALLED.equals(pharmacyStatus))) {
            throw new BizException(ErrorCode.CONFLICT, "处方当前状态不允许药师决定: " + pharmacyStatus);
        }
        long registrationId = PharmacyRules.parseUpstreamLong(prescription.getRegistrationId(), "registrationId");
        long patientId = PharmacyRules.parseUpstreamLong(prescription.getPatientId(), "patientId");

        PharmacyReview review = latestReview(prescriptionNo);
        if (review == null) {
            throw new BizException(ErrorCode.CONFLICT, "该处方尚未生成 AI 审方意见，请先执行 LI-WS-08");
        }
        if (review.getFinalDecision() != null) {
            throw new BizException(ErrorCode.CONFLICT, "该处方已有药师最终决定: " + review.getFinalDecision());
        }

        Instant now = Instant.now();
        review.setPharmacistId(Long.valueOf(doctorText));
        review.setFinalDecision(finalDecision);
        review.setFinalRemark(finalRemark);
        review.setReviewedAt(now);
        review.setUpdatedAt(now);
        reviewMapper.updateById(review);

        PharmacyQueue queue = queueMapper.selectOne(Wrappers.<PharmacyQueue>lambdaQuery()
                .eq(PharmacyQueue::getPrescriptionNo, prescriptionNo));
        Instant checkInTime = queue == null ? null : queue.getCheckInTime();
        Instant callTime = queue == null ? null : queue.getCallTime();
        boolean pass = SUGGESTION_PASS.equals(finalDecision);
        PharmacyStatusWriteback writeback = new PharmacyStatusWriteback(
                pass ? PharmacyRules.STATUS_REVIEWED : PharmacyRules.STATUS_REJECTED,
                null, null, null, doctorText, finalDecision, finalRemark,
                pass ? null : finalRemark, checkInTime, callTime,
                null, null, null, null);
        prescriptionWritebackPort.writePharmacyStatus(prescriptionNo, writeback, idempotencyKey);

        if (queue != null) {
            if (pass) {
                if (PharmacyQueueService.STATE_WAITING.equals(queue.getQueueState())
                        || PharmacyQueueService.STATE_CALLING.equals(queue.getQueueState())
                        || PharmacyQueueService.STATE_SERVING.equals(queue.getQueueState())) {
                    queue.setQueueState(PharmacyQueueService.STATE_SERVING);
                    queue.setUpdatedAt(now);
                    queueMapper.updateById(queue);
                }
            } else if (!PharmacyQueueService.STATE_DONE.equals(queue.getQueueState())) {
                queue.setQueueState(PharmacyQueueService.STATE_DONE);
                queue.setFinishTime(now);
                queue.setUpdatedAt(now);
                queueMapper.updateById(queue);
            }
        }
        return new ReviewDecisionResponse(review.getId() == null ? null : String.valueOf(review.getId()),
                prescriptionNo, String.valueOf(registrationId), String.valueOf(patientId), doctorText,
                review.getAiSuggestion(), review.getAiRemark(), finalDecision, finalRemark, now);
    }

    // ------------------------------------------------------------------ helpers

    private PrescriptionView requirePrescription(String prescriptionNo) {
        PrescriptionView prescription = prescriptionQueryPort.getPrescription(prescriptionNo);
        if (prescription == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "处方不存在: " + prescriptionNo);
        }
        if (prescription.getPrescriptionNo() != null && !prescriptionNo.equals(prescription.getPrescriptionNo())) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组处方响应的处方号与请求不一致");
        }
        return prescription;
    }

    private PharmacyReview latestReview(String prescriptionNo) {
        return reviewMapper.selectOne(Wrappers.<PharmacyReview>lambdaQuery()
                .eq(PharmacyReview::getPrescriptionNo, prescriptionNo)
                .orderByDesc(PharmacyReview::getCreatedAt)
                .orderByDesc(PharmacyReview::getId)
                .last("LIMIT 1"));
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return String.valueOf(value);
        }
    }
}
