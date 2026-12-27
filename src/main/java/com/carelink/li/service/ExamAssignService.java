package com.carelink.li.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.ExamAssignRequest;
import com.carelink.li.dto.ExamAssignResponse;
import com.carelink.li.dto.ExamExecutionWriteback;
import com.carelink.li.dto.ai.AssignAiInput;
import com.carelink.li.dto.ai.AssignAiOutput;
import com.carelink.li.entity.ExamExecution;
import com.carelink.li.entity.ExamQueue;
import com.carelink.li.entity.MedicalEquipment;
import com.carelink.li.entity.MedicalTechnology;
import com.carelink.li.entity.TechEquipmentRel;
import com.carelink.li.mapper.ExamExecutionMapper;
import com.carelink.li.mapper.ExamQueueMapper;
import com.carelink.li.mapper.MedicalEquipmentMapper;
import com.carelink.li.mapper.MedicalTechnologyMapper;
import com.carelink.li.mapper.TechEquipmentRelMapper;
import com.carelink.li.port.AiStructuredPort;
import com.carelink.li.port.ExamExecutionWritebackPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * LI-WS-02 AI 分诊。只处理已入队且尚未分配仪器的检查分项。
 * AI 只从候选 equipmentRef 中选择；失败或结果不可用时按负载最低、同分取先出现者本地分配。
 */
@Service
public class ExamAssignService {

    public static final String ACTION = "LI-WS-02";
    public static final String CALLER = "li-exam-workstation";
    public static final String SCENE = "ASSIGN";
    public static final String STATE_CHECKED_IN = "CHECKED_IN";
    public static final String STATE_ASSIGNED = "ASSIGNED";
    public static final String QUEUE_WAITING = "WAITING";

    private final ExamExecutionMapper executionMapper;
    private final ExamQueueMapper queueMapper;
    private final MedicalTechnologyMapper technologyMapper;
    private final TechEquipmentRelMapper relMapper;
    private final MedicalEquipmentMapper equipmentMapper;
    private final AiStructuredPort aiStructuredPort;
    private final ExamExecutionWritebackPort writebackPort;
    private final IdempotencyService idempotencyService;
    private final AiInvokeLogService invokeLogService;
    private final ObjectMapper objectMapper;

    public ExamAssignService(ExamExecutionMapper executionMapper,
                             ExamQueueMapper queueMapper,
                             MedicalTechnologyMapper technologyMapper,
                             TechEquipmentRelMapper relMapper,
                             MedicalEquipmentMapper equipmentMapper,
                             AiStructuredPort aiStructuredPort,
                             ExamExecutionWritebackPort writebackPort,
                             IdempotencyService idempotencyService,
                             AiInvokeLogService invokeLogService,
                             ObjectMapper objectMapper) {
        this.executionMapper = executionMapper;
        this.queueMapper = queueMapper;
        this.technologyMapper = technologyMapper;
        this.relMapper = relMapper;
        this.equipmentMapper = equipmentMapper;
        this.aiStructuredPort = aiStructuredPort;
        this.writebackPort = writebackPort;
        this.idempotencyService = idempotencyService;
        this.invokeLogService = invokeLogService;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public ExamAssignResponse assign(String idempotencyKey, ExamAssignRequest request) {
        long examRequestId = PharmacyRules.parseRequestId(request == null ? null : request.examRequestId(),
                "examRequestId");
        return idempotencyService.execute(CALLER, ACTION, idempotencyKey,
                new AssignFingerprint(String.valueOf(examRequestId)), ExamAssignResponse.class,
                () -> doAssign(examRequestId, idempotencyKey));
    }

    private ExamAssignResponse doAssign(long examRequestId, String idempotencyKey) {
        ExamExecution execution = executionMapper.selectOne(Wrappers.<ExamExecution>lambdaQuery()
                .eq(ExamExecution::getExamRequestId, examRequestId));
        if (execution == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "检查执行任务不存在: " + examRequestId);
        }
        if (Boolean.TRUE.equals(execution.getCancelled())) {
            throw new BizException(ErrorCode.CONFLICT, "检查任务已撤销，不能分诊");
        }
        ExamQueue queue = queueMapper.selectOne(Wrappers.<ExamQueue>lambdaQuery()
                .eq(ExamQueue::getExamRequestId, examRequestId));
        if (queue == null) {
            throw new BizException(ErrorCode.CONFLICT, "检查任务尚未入队，不能分诊");
        }
        if (execution.getEquipmentId() != null && queue.getEquipmentId() != null) {
            return toResponse(execution, queue, true);
        }
        if (!STATE_CHECKED_IN.equals(execution.getExamState())) {
            throw new BizException(ErrorCode.CONFLICT, "当前检查状态不允许分诊: " + execution.getExamState());
        }
        if (!QUEUE_WAITING.equals(queue.getQueueState())) {
            throw new BizException(ErrorCode.CONFLICT, "当前队列状态不允许分诊: " + queue.getQueueState());
        }

        List<CandidateEquipment> candidates = loadCandidates(execution);
        if (candidates.isEmpty()) {
            throw new BizException(ErrorCode.CONFLICT, "当前没有可分配的仪器");
        }

        AssignAiInput aiInput = toAiInput(candidates);
        String requestId = UUID.randomUUID().toString();
        CandidateEquipment chosen = null;
        String reason = null;
        boolean aiUsed = false;
        String aiError = null;
        AssignAiOutput aiOutput = null;
        try {
            JsonNode output = aiStructuredPort.invoke(requestId, SCENE, aiInput);
            aiOutput = objectMapper.treeToValue(output, AssignAiOutput.class);
            chosen = findCandidate(candidates, aiOutput == null ? null : aiOutput.equipmentRef());
            if (chosen == null) {
                aiError = "AI 返回的 equipmentRef 不在候选集合中";
            } else if (!stillAssignable(chosen.equipment())) {
                aiError = "AI 选中的仪器当前不可用";
                chosen = null;
            } else {
                reason = PharmacyRules.trimToNull(aiOutput.reason());
                if (reason == null) {
                    reason = "AI 分诊选定仪器";
                }
                aiUsed = true;
            }
        } catch (BizException e) {
            aiError = e.getMessage();
        } catch (Exception e) {
            aiError = "AI 分诊输出无法解析";
        }

        if (chosen == null) {
            chosen = localFallback(candidates);
            reason = "AI 分诊失败，按本地队列规则分配：" + (aiError == null ? "无可用 AI 结果" : aiError);
        }
        reason = PharmacyRules.truncate(reason, 500);

        Instant now = Instant.now();
        execution.setEquipmentId(chosen.equipment().getId());
        execution.setAssignReason(reason);
        execution.setExamState(STATE_ASSIGNED);
        execution.setUpdatedAt(now);
        executionMapper.updateById(execution);

        queue.setEquipmentId(chosen.equipment().getId());
        queue.setUpdatedAt(now);
        queueMapper.updateById(queue);

        writebackPort.writeExecution(String.valueOf(examRequestId),
                new ExamExecutionWriteback(STATE_ASSIGNED, String.valueOf(chosen.equipment().getId()), reason,
                        null, null, null, null),
                idempotencyKey);

        invokeLogService.write(SCENE, String.valueOf(examRequestId), requestId,
                execution.getRegistrationId(), execution.getPatientId(),
                aiInput, aiUsed ? aiOutput : Map.of("fallback", true, "reason", reason),
                aiUsed, aiUsed ? null : aiError);

        return new ExamAssignResponse(String.valueOf(examRequestId), String.valueOf(execution.getExamOrderId()),
                String.valueOf(chosen.equipment().getId()), chosen.equipmentRef(), reason, STATE_ASSIGNED, aiUsed);
    }

    private List<CandidateEquipment> loadCandidates(ExamExecution execution) {
        MedicalTechnology technology = technologyMapper.selectById(execution.getMedicalTechnologyId());
        if (technology == null || !Boolean.TRUE.equals(technology.getEnabled())) {
            throw new BizException(ErrorCode.CONFLICT, "检查项目不存在或已停用");
        }
        List<TechEquipmentRel> rels = relMapper.selectList(Wrappers.<TechEquipmentRel>lambdaQuery()
                .eq(TechEquipmentRel::getMedicalTechnologyId, technology.getId())
                .eq(TechEquipmentRel::getEnabled, Boolean.TRUE)
                .orderByAsc(TechEquipmentRel::getEquipmentId));
        List<CandidateEquipment> candidates = new ArrayList<CandidateEquipment>();
        for (TechEquipmentRel rel : rels) {
            MedicalEquipment equipment = equipmentMapper.selectById(rel.getEquipmentId());
            if (equipment == null || !equipment.isAssignable()) {
                continue;
            }
            if (technology.getDepartmentId() != null && equipment.getDepartmentId() != null
                    && !technology.getDepartmentId().equals(equipment.getDepartmentId())) {
                continue;
            }
            String requiredType = PharmacyRules.trimToNull(technology.getRequiredEquipType());
            if (requiredType != null && equipment.getEquipType() != null
                    && !requiredType.equals(equipment.getEquipType())) {
                continue;
            }
            candidates.add(new CandidateEquipment(equipment, equipmentRef(equipment), currentLoad(equipment.getId()),
                    projectType(technology, equipment)));
        }
        return candidates;
    }

    private int currentLoad(Long equipmentId) {
        Long count = queueMapper.selectCount(Wrappers.<ExamQueue>lambdaQuery()
                .eq(ExamQueue::getEquipmentId, equipmentId)
                .in(ExamQueue::getQueueState, List.of("WAITING", "CALLING", "SERVING")));
        return count == null ? 0 : count.intValue();
    }

    private static AssignAiInput toAiInput(List<CandidateEquipment> candidates) {
        List<AssignAiInput.Candidate> items = new ArrayList<AssignAiInput.Candidate>();
        for (CandidateEquipment candidate : candidates) {
            items.add(new AssignAiInput.Candidate(candidate.equipmentRef(), candidate.projectType(), candidate.load()));
        }
        return new AssignAiInput(items);
    }

    private static CandidateEquipment findCandidate(List<CandidateEquipment> candidates, String equipmentRef) {
        String ref = PharmacyRules.trimToNull(equipmentRef);
        if (ref == null) {
            return null;
        }
        for (CandidateEquipment candidate : candidates) {
            if (ref.equals(candidate.equipmentRef())) {
                return candidate;
            }
        }
        return null;
    }

    private boolean stillAssignable(MedicalEquipment equipment) {
        MedicalEquipment latest = equipmentMapper.selectById(equipment.getId());
        return latest != null && latest.isAssignable();
    }

    private static CandidateEquipment localFallback(List<CandidateEquipment> candidates) {
        return candidates.stream()
                .min(Comparator.comparingInt(CandidateEquipment::load)
                        .thenComparing(CandidateEquipment::equipmentRef))
                .orElseThrow(() -> new BizException(ErrorCode.CONFLICT, "当前没有可分配的仪器"));
    }

    private static String equipmentRef(MedicalEquipment equipment) {
        String code = PharmacyRules.trimToNull(equipment.getEquipCode());
        return code == null ? String.valueOf(equipment.getId()) : code;
    }

    private static String projectType(MedicalTechnology technology, MedicalEquipment equipment) {
        String required = PharmacyRules.trimToNull(technology.getRequiredEquipType());
        if (required != null) {
            return required;
        }
        String equipType = PharmacyRules.trimToNull(equipment.getEquipType());
        return equipType == null ? technology.getTechType() : equipType;
    }

    private ExamAssignResponse toResponse(ExamExecution execution, ExamQueue queue, boolean replay) {
        MedicalEquipment equipment = equipmentMapper.selectById(execution.getEquipmentId());
        String ref = equipment == null ? String.valueOf(execution.getEquipmentId()) : equipmentRef(equipment);
        return new ExamAssignResponse(String.valueOf(execution.getExamRequestId()),
                String.valueOf(execution.getExamOrderId()),
                String.valueOf(execution.getEquipmentId()),
                ref,
                execution.getAssignReason(),
                execution.getExamState(),
                replay && execution.getAssignReason() != null && !execution.getAssignReason().startsWith("AI 分诊失败"));
    }

    private record AssignFingerprint(String examRequestId) {
    }

    private record CandidateEquipment(MedicalEquipment equipment, String equipmentRef, int load, String projectType) {
    }
}
