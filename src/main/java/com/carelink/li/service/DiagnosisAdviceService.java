package com.carelink.li.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.DiagnosisAdviceResponse;
import com.carelink.li.dto.ai.DiagnosisAiInput;
import com.carelink.li.dto.ai.DiagnosisAiOutput;
import com.carelink.li.dto.ref.AllergyItemView;
import com.carelink.li.dto.ref.AllergyView;
import com.carelink.li.dto.ref.EmrSummaryView;
import com.carelink.li.entity.AiDiagnosisAdvice;
import com.carelink.li.entity.ExamExecution;
import com.carelink.li.mapper.AiDiagnosisAdviceMapper;
import com.carelink.li.mapper.ExamExecutionMapper;
import com.carelink.li.port.AiStructuredPort;
import com.carelink.li.port.AllergyQueryPort;
import com.carelink.li.port.EmrSummaryPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * LI-AI-01 查询 AI 诊断。全部项目 DONE 后才生成；结果或过敏史不齐时不调用模型。
 * 建议只供门诊医生参考。
 */
@Service
public class DiagnosisAdviceService {

    public static final String SCENE = "DIAGNOSIS";
    public static final String PURPOSE = "EXAM_DIAGNOSIS";
    public static final String STATUS_READY = "READY";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATE_DONE = "DONE";

    private final ExamExecutionMapper executionMapper;
    private final AiDiagnosisAdviceMapper adviceMapper;
    private final AllergyQueryPort allergyQueryPort;
    private final EmrSummaryPort emrSummaryPort;
    private final AiStructuredPort aiStructuredPort;
    private final AiInvokeLogService invokeLogService;
    private final ObjectMapper objectMapper;

    public DiagnosisAdviceService(ExamExecutionMapper executionMapper,
                                  AiDiagnosisAdviceMapper adviceMapper,
                                  AllergyQueryPort allergyQueryPort,
                                  EmrSummaryPort emrSummaryPort,
                                  AiStructuredPort aiStructuredPort,
                                  AiInvokeLogService invokeLogService,
                                  ObjectMapper objectMapper) {
        this.executionMapper = executionMapper;
        this.adviceMapper = adviceMapper;
        this.allergyQueryPort = allergyQueryPort;
        this.emrSummaryPort = emrSummaryPort;
        this.aiStructuredPort = aiStructuredPort;
        this.invokeLogService = invokeLogService;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public DiagnosisAdviceResponse getOrGenerate(String examOrderIdRaw) {
        long examOrderId = PharmacyRules.parseRequestId(examOrderIdRaw, "examOrderId");
        AiDiagnosisAdvice existing = adviceMapper.selectOne(Wrappers.<AiDiagnosisAdvice>lambdaQuery()
                .eq(AiDiagnosisAdvice::getExamOrderId, examOrderId));
        if (existing != null && STATUS_READY.equals(existing.getStatus())) {
            return toResponse(existing);
        }

        List<ExamExecution> items = executionMapper.selectList(Wrappers.<ExamExecution>lambdaQuery()
                .eq(ExamExecution::getExamOrderId, examOrderId)
                .orderByAsc(ExamExecution::getExamRequestId));
        if (items.isEmpty()) {
            throw new BizException(ErrorCode.NOT_FOUND, "检查总单不存在: " + examOrderId);
        }
        for (ExamExecution item : items) {
            if (Boolean.TRUE.equals(item.getCancelled())) {
                continue;
            }
            if (!STATE_DONE.equals(item.getExamState()) || PharmacyRules.trimToNull(item.getExamResult()) == null) {
                throw new BizException(ErrorCode.CONFLICT, "检查尚未全部完成，暂不能生成 AI 诊断");
            }
        }

        ExamExecution first = items.get(0);
        String allergyStatus = null;
        AllergyView allergyView = null;
        String failReason = null;
        try {
            allergyView = allergyQueryPort.getAllergies(String.valueOf(first.getPatientId()),
                    String.valueOf(first.getRegistrationId()), PURPOSE);
            if (allergyView == null) {
                failReason = "过敏史未获取";
            } else {
                allergyStatus = PharmacyRules.trimToNull(allergyView.getAllergyStatus());
                if (!"HAS_ALLERGY".equals(allergyStatus) && !"NONE_KNOWN".equals(allergyStatus)) {
                    failReason = "过敏状态为 " + allergyStatus + "，不能据此生成诊断建议";
                }
            }
        } catch (BizException e) {
            failReason = "过敏史未获取: " + e.getMessage();
        }

        EmrSummaryView summary = null;
        if (failReason == null) {
            try {
                summary = emrSummaryPort.getSummary(String.valueOf(first.getRegistrationId()));
            } catch (BizException e) {
                failReason = "病历摘要未获取: " + e.getMessage();
            }
        }

        DiagnosisAiInput input = buildInput(items, summary, allergyView, allergyStatus);
        String requestId = null;
        DiagnosisAiOutput output = null;
        boolean success = false;
        if (failReason == null) {
            requestId = UUID.randomUUID().toString();
            try {
                JsonNode node = aiStructuredPort.invoke(requestId, SCENE, input);
                output = objectMapper.treeToValue(node, DiagnosisAiOutput.class);
                if (output == null || PharmacyRules.trimToNull(output.diagnosisAdvice()) == null) {
                    failReason = "AI 诊断输出缺少 diagnosisAdvice";
                } else if (output.missingFields() != null && !output.missingFields().isEmpty()) {
                    failReason = "AI 诊断仍缺少字段: " + String.join("、", output.missingFields());
                } else {
                    success = true;
                }
            } catch (BizException e) {
                failReason = e.getMessage();
            } catch (Exception e) {
                failReason = "AI 诊断输出无法解析";
            }
        }

        Instant now = Instant.now();
        AiDiagnosisAdvice advice = existing == null ? new AiDiagnosisAdvice() : existing;
        advice.setExamOrderId(examOrderId);
        advice.setRegistrationId(first.getRegistrationId());
        advice.setPatientId(first.getPatientId());
        if (success) {
            advice.setDiagnosisAdvice(output.diagnosisAdvice().strip());
            advice.setEvidence(PharmacyRules.trimToNull(output.evidence()));
            advice.setStatus(STATUS_READY);
        } else {
            advice.setDiagnosisAdvice("AI 诊断失败，请医生根据原始检查结果判断");
            advice.setEvidence(failReason);
            advice.setStatus(STATUS_FAILED);
        }
        advice.setAllergyStatus(allergyStatus == null ? "UNKNOWN" : allergyStatus);
        advice.setUpdatedAt(now);
        if (existing == null) {
            advice.setCreatedAt(now);
            adviceMapper.insert(advice);
        } else {
            adviceMapper.updateById(advice);
        }

        invokeLogService.write(SCENE, String.valueOf(examOrderId), requestId,
                first.getRegistrationId(), first.getPatientId(), input,
                success ? output : failReason, success, success ? null : failReason);
        DiagnosisAdviceResponse response = toResponse(advice);
        if (allergyStatus == null) {
            return new DiagnosisAdviceResponse(response.adviceId(), response.examOrderId(),
                    response.diagnosisAdvice(), response.evidence(), null, response.status());
        }
        return response;
    }

    private static DiagnosisAiInput buildInput(List<ExamExecution> items, EmrSummaryView summary,
                                               AllergyView allergyView, String allergyStatus) {
        List<DiagnosisAiInput.ResultItem> results = new ArrayList<DiagnosisAiInput.ResultItem>();
        String purpose = null;
        for (ExamExecution item : items) {
            if (Boolean.TRUE.equals(item.getCancelled())) {
                continue;
            }
            String name = PharmacyRules.trimToNull(item.getItemName());
            if (name == null) {
                name = "检查项目" + item.getExamRequestId();
            }
            results.add(new DiagnosisAiInput.ResultItem(name, item.getExamResult().strip(), null));
            if (purpose == null) {
                purpose = PharmacyRules.trimToNull(item.getRequestInfo());
            }
        }
        return new DiagnosisAiInput(results, purpose, patientSummary(summary), allergyText(allergyView, allergyStatus));
    }

    private static String patientSummary(EmrSummaryView summary) {
        if (summary == null) {
            return null;
        }
        List<String> parts = new ArrayList<String>();
        addPart(parts, "主诉", summary.getChiefComplaint());
        addPart(parts, "现病史", summary.getPresentIllness());
        addPart(parts, "体格检查", summary.getPhysicalExam());
        addPart(parts, "初步诊断", summary.getInitialDiagnosis());
        if (parts.isEmpty()) {
            return null;
        }
        return PharmacyRules.truncate(String.join("；", parts), 1000);
    }

    private static void addPart(List<String> parts, String label, String value) {
        String text = PharmacyRules.trimToNull(value);
        if (text != null) {
            parts.add(label + "：" + text);
        }
    }

    static String allergyText(AllergyView view, String status) {
        if ("NONE_KNOWN".equals(status)) {
            return "无已知过敏";
        }
        if (!"HAS_ALLERGY".equals(status) || view == null || view.getItems() == null) {
            return status;
        }
        List<String> names = new ArrayList<String>();
        for (AllergyItemView item : view.getItems()) {
            if (item == null || !"CONFIRMED".equals(item.getStatus())) {
                continue;
            }
            String name = PharmacyRules.trimToNull(item.getAllergenName());
            if (name != null) {
                names.add(name);
            }
        }
        if (names.isEmpty()) {
            return "已知过敏";
        }
        return String.join("、", names) + "过敏";
    }

    private static DiagnosisAdviceResponse toResponse(AiDiagnosisAdvice advice) {
        return new DiagnosisAdviceResponse(
                advice.getId() == null ? null : String.valueOf(advice.getId()),
                String.valueOf(advice.getExamOrderId()),
                advice.getDiagnosisAdvice(),
                advice.getEvidence(),
                advice.getAllergyStatus(),
                advice.getStatus());
    }
}
