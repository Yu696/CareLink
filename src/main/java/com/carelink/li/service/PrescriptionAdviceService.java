package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.DrugView;
import com.carelink.li.dto.InteractionCheckRequest;
import com.carelink.li.dto.InteractionCheckResponse;
import com.carelink.li.dto.InteractionItem;
import com.carelink.li.dto.PharmacyReviewAiAdvice;
import com.carelink.li.dto.PharmacyReviewAiInput;
import com.carelink.li.dto.PharmacyReviewAiRequest;
import com.carelink.li.dto.PrescriptionAdviceRequest;
import com.carelink.li.dto.PrescriptionAdviceResponse;
import com.carelink.li.dto.ShortageItem;
import com.carelink.li.dto.StockCheckRequest;
import com.carelink.li.dto.StockCheckResponse;
import com.carelink.li.dto.ref.AllergyView;
import com.carelink.li.port.AllergyQueryPort;
import com.carelink.li.port.PharmacyReviewAiPort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 沈组门诊开方前审核。复用 PHARMACY_REVIEW 场景，但不写药师审方记录，也不改处方、收费或库存。
 */
@Service
public class PrescriptionAdviceService {

    public static final String ACTION = "PRESCRIPTION_ADVICE";
    public static final String CALLER_SHEN = "shen-internal";

    private static final Set<String> VALID_AI_SUGGESTIONS = Set.of(
            PharmacyReviewService.SUGGESTION_PASS,
            PharmacyReviewService.SUGGESTION_REJECT,
            PharmacyReviewService.SUGGESTION_UNCHECKED);
    private static final int MAX_DIAGNOSIS_LENGTH = 1000;
    private static final int MAX_USAGE_LENGTH = 255;
    private static final int MAX_AI_REMARK_LENGTH = 1000;

    public record AdviceFingerprint(String registrationId, String patientId, String doctorId, String diagnosis,
                                    String previousPrescriptionNo, List<PrescriptionAdviceRequest.Item> items) {
    }

    private record DraftItem(String drugId, String drugName, String drugUsage, BigDecimal drugNumber) {
    }

    private final AllergyQueryPort allergyQueryPort;
    private final PharmacyReviewAiPort pharmacyReviewAiPort;
    private final DrugService drugService;
    private final AiInvokeLogService invokeLogService;
    private final IdempotencyService idempotencyService;

    public PrescriptionAdviceService(AllergyQueryPort allergyQueryPort,
                                     PharmacyReviewAiPort pharmacyReviewAiPort,
                                     DrugService drugService,
                                     AiInvokeLogService invokeLogService,
                                     IdempotencyService idempotencyService) {
        this.allergyQueryPort = allergyQueryPort;
        this.pharmacyReviewAiPort = pharmacyReviewAiPort;
        this.drugService = drugService;
        this.invokeLogService = invokeLogService;
        this.idempotencyService = idempotencyService;
    }

    @Transactional
    public PrescriptionAdviceResponse advise(String idempotencyKey, PrescriptionAdviceRequest request) {
        PrescriptionAdviceRequest normalized = normalize(request);
        return idempotencyService.execute(CALLER_SHEN, ACTION, idempotencyKey,
                new AdviceFingerprint(normalized.registrationId(), normalized.patientId(), normalized.doctorId(),
                        normalized.diagnosis(), normalized.previousPrescriptionNo(), normalized.items()),
                PrescriptionAdviceResponse.class,
                () -> doAdvise(normalized));
    }

    private PrescriptionAdviceResponse doAdvise(PrescriptionAdviceRequest request) {
        long registrationId = PharmacyRules.parseRequestId(request.registrationId(), "registrationId");
        long patientId = PharmacyRules.parseRequestId(request.patientId(), "patientId");
        List<DraftItem> items = loadDraftItems(request.items());

        List<String> warnings = new ArrayList<String>();
        boolean insufficient = false;

        boolean allergyFetched = false;
        String allergyStatus = null;
        AllergyView allergyView = null;
        try {
            allergyView = allergyQueryPort.getAllergies(request.patientId(), request.registrationId(),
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
        } else if (!PharmacyReviewService.ALLERGY_HAS_ALLERGY.equals(allergyStatus)
                && !PharmacyReviewService.ALLERGY_NONE_KNOWN.equals(allergyStatus)) {
            warnings.add("过敏状态为 " + allergyStatus + "，不能据此得出安全结论");
            insufficient = true;
        }

        boolean interactionUnchecked = true;
        List<InteractionItem> interactions = List.of();
        LinkedHashSet<String> drugIds = new LinkedHashSet<String>();
        for (DraftItem item : items) {
            drugIds.add(item.drugId());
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

        boolean stockEnough = true;
        List<ShortageItem> shortageItems = List.of();
        try {
            List<StockCheckRequest.Item> stockItems = new ArrayList<StockCheckRequest.Item>();
            for (DraftItem item : items) {
                stockItems.add(new StockCheckRequest.Item(item.drugId(), item.drugNumber()));
            }
            StockCheckResponse stock = drugService.checkStock(new StockCheckRequest(stockItems));
            stockEnough = stock.enough();
            shortageItems = stock.shortageItems();
            if (!stockEnough) {
                warnings.add("拟开药品库存不足，请医生改方或确认后再保存");
            }
        } catch (BizException e) {
            warnings.add("库存校验失败: " + e.getMessage());
            stockEnough = false;
            insufficient = true;
        }

        String diagnosis = PharmacyRules.trimToNull(request.diagnosis());
        if (diagnosis == null) {
            warnings.add("处方诊断摘要缺失");
            insufficient = true;
        }

        List<PharmacyReviewAiInput.Item> inputItems = new ArrayList<PharmacyReviewAiInput.Item>();
        for (DraftItem item : items) {
            inputItems.add(new PharmacyReviewAiInput.Item(item.drugName(), item.drugUsage(), null, null));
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

        String suggestion;
        String remark;
        List<String> finalWarnings = new ArrayList<String>(warnings);
        boolean aiCalled = false;
        boolean aiSuccess = false;
        String aiError = null;
        String requestId = null;
        PharmacyReviewAiAdvice advice = null;

        if (insufficient) {
            suggestion = PharmacyReviewService.SUGGESTION_UNCHECKED;
            remark = "开方前审核所需信息不足：" + String.join("；", warnings);
            aiError = PharmacyRules.truncate("开方前审核前置信息不足，未调用 AI：" + String.join("；", warnings), 500);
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
                suggestion = PharmacyReviewService.SUGGESTION_UNCHECKED;
                remark = "AI 开方前审核失败或输出不合规，未能给出建议：" + aiError;
                finalWarnings.add("AI 开方前审核失败: " + aiError);
            }
        }
        remark = PharmacyRules.truncate(remark, MAX_AI_REMARK_LENGTH);

        String bizId = request.previousPrescriptionNo() == null
                ? "REG-" + registrationId
                : request.previousPrescriptionNo();
        invokeLogService.write(PharmacyRules.AI_SCENE_PHARMACY_REVIEW, bizId, aiCalled ? requestId : null,
                registrationId, patientId, aiInput,
                new PharmacyReviewAiAdvice(suggestion, remark, finalWarnings),
                aiSuccess, aiError);

        return new PrescriptionAdviceResponse(request.registrationId(), request.patientId(), request.doctorId(),
                suggestion, remark, finalWarnings, allergyFetched ? allergyStatus : null, allergyFetched,
                interactionUnchecked, stockEnough, shortageItems);
    }

    private PrescriptionAdviceRequest normalize(PrescriptionAdviceRequest request) {
        if (request == null) {
            throw new BizException(ErrorCode.INVALID, "请求体不能为空");
        }
        String registrationId = String.valueOf(PharmacyRules.parseRequestId(request.registrationId(), "registrationId"));
        String patientId = String.valueOf(PharmacyRules.parseRequestId(request.patientId(), "patientId"));
        String doctorId = String.valueOf(PharmacyRules.parseRequestId(request.doctorId(), "doctorId"));
        String diagnosis = PharmacyRules.trimToNull(request.diagnosis());
        if (diagnosis != null && diagnosis.length() > MAX_DIAGNOSIS_LENGTH) {
            throw new BizException(ErrorCode.INVALID, "diagnosis 长度不能超过 " + MAX_DIAGNOSIS_LENGTH);
        }
        String previousPrescriptionNo = PharmacyRules.trimToNull(request.previousPrescriptionNo());
        if (previousPrescriptionNo != null) {
            previousPrescriptionNo = PharmacyRules.requirePrescriptionNo(previousPrescriptionNo);
        }
        if (request.items() == null || request.items().isEmpty()) {
            throw new BizException(ErrorCode.INVALID, "items 不能为空");
        }
        if (request.items().size() > DrugService.MAX_BATCH_SIZE) {
            throw new BizException(ErrorCode.INVALID, "items 最多 " + DrugService.MAX_BATCH_SIZE + " 条");
        }
        List<PrescriptionAdviceRequest.Item> items = new ArrayList<PrescriptionAdviceRequest.Item>();
        for (PrescriptionAdviceRequest.Item item : request.items()) {
            if (item == null) {
                throw new BizException(ErrorCode.INVALID, "items 不能包含空项");
            }
            String drugId = String.valueOf(PharmacyRules.parseRequestId(item.drugId(), "drugId"));
            String usage = PharmacyRules.trimToNull(item.drugUsage());
            if (usage != null && usage.length() > MAX_USAGE_LENGTH) {
                throw new BizException(ErrorCode.INVALID, "drugUsage 长度不能超过 " + MAX_USAGE_LENGTH);
            }
            if (item.drugNumber() == null || item.drugNumber().compareTo(BigDecimal.ZERO) <= 0) {
                throw new BizException(ErrorCode.INVALID, "drugNumber 必须大于 0");
            }
            items.add(new PrescriptionAdviceRequest.Item(drugId, usage, item.drugNumber()));
        }
        return new PrescriptionAdviceRequest(registrationId, patientId, doctorId, diagnosis, previousPrescriptionNo,
                List.copyOf(items));
    }

    private List<DraftItem> loadDraftItems(List<PrescriptionAdviceRequest.Item> items) {
        List<DraftItem> drafts = new ArrayList<DraftItem>();
        for (PrescriptionAdviceRequest.Item item : items) {
            DrugView drug = drugService.getDrug(item.drugId());
            drafts.add(new DraftItem(drug.drugId(), drug.drugName(), item.drugUsage(), item.drugNumber()));
        }
        return drafts;
    }
}
