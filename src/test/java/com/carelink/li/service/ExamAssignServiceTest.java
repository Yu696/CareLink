package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.ExamAssignRequest;
import com.carelink.li.dto.ExamAssignResponse;
import com.carelink.li.dto.ExamExecutionWriteback;
import com.carelink.li.entity.ExamExecution;
import com.carelink.li.entity.ExamQueue;
import com.carelink.li.entity.IdempotencyRecord;
import com.carelink.li.entity.MedicalEquipment;
import com.carelink.li.entity.MedicalTechnology;
import com.carelink.li.entity.TechEquipmentRel;
import com.carelink.li.mapper.ExamExecutionMapper;
import com.carelink.li.mapper.ExamQueueMapper;
import com.carelink.li.mapper.IdempotencyRecordMapper;
import com.carelink.li.mapper.MedicalEquipmentMapper;
import com.carelink.li.mapper.MedicalTechnologyMapper;
import com.carelink.li.mapper.TechEquipmentRelMapper;
import com.carelink.li.port.AiStructuredPort;
import com.carelink.li.port.ExamExecutionWritebackPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExamAssignServiceTest {

    private static final String KEY = "assign-key-1";

    @Mock
    private ExamExecutionMapper executionMapper;
    @Mock
    private ExamQueueMapper queueMapper;
    @Mock
    private MedicalTechnologyMapper technologyMapper;
    @Mock
    private TechEquipmentRelMapper relMapper;
    @Mock
    private MedicalEquipmentMapper equipmentMapper;
    @Mock
    private AiStructuredPort aiStructuredPort;
    @Mock
    private ExamExecutionWritebackPort writebackPort;
    @Mock
    private IdempotencyRecordMapper recordMapper;
    @Mock
    private AiInvokeLogService invokeLogService;

    private ObjectMapper objectMapper;
    private ExamAssignService service;

    @BeforeEach
    void setUp() {
        objectMapper = JsonMapper.builder()
                .addModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .build();
        IdempotencyService idempotencyService = new IdempotencyService(recordMapper, objectMapper);
        service = new ExamAssignService(executionMapper, queueMapper, technologyMapper, relMapper, equipmentMapper,
                aiStructuredPort, writebackPort, idempotencyService, invokeLogService, objectMapper);
    }

    @Test
    void assignUsesAiChoiceWhenCandidateIsValid() {
        stubReadyTask();
        stubCandidates();
        ObjectNode output = objectMapper.createObjectNode();
        output.put("equipmentRef", "EQ-02");
        output.put("reason", "候选设备中负载最低");
        when(aiStructuredPort.invoke(anyString(), eq("ASSIGN"), any())).thenReturn(output);

        ExamAssignResponse response = service.assign(KEY, new ExamAssignRequest("701"));

        assertThat(response.equipmentRef()).isEqualTo("EQ-02");
        assertThat(response.equipmentId()).isEqualTo("12");
        assertThat(response.assignReason()).isEqualTo("候选设备中负载最低");
        assertThat(response.examState()).isEqualTo("ASSIGNED");
        assertThat(response.aiUsed()).isTrue();
        verify(writebackPort).writeExecution(eq("701"), any(ExamExecutionWriteback.class), eq(KEY));
        verify(recordMapper).insert(any(IdempotencyRecord.class));
    }

    @Test
    void assignFallsBackLocallyWhenAiFails() {
        stubReadyTask();
        stubCandidates();
        when(aiStructuredPort.invoke(anyString(), eq("ASSIGN"), any()))
                .thenThrow(new BizException(ErrorCode.UNAVAILABLE, "余组公共 AI 暂不可用"));

        ExamAssignResponse response = service.assign(KEY, new ExamAssignRequest("701"));

        assertThat(response.equipmentRef()).isEqualTo("EQ-02");
        assertThat(response.aiUsed()).isFalse();
        assertThat(response.assignReason()).contains("本地队列规则");
        verify(writebackPort).writeExecution(eq("701"), any(ExamExecutionWriteback.class), eq(KEY));
    }

    @Test
    void assignRejectsWhenTaskNotQueued() {
        when(executionMapper.selectOne(any())).thenReturn(execution());
        when(queueMapper.selectOne(any())).thenReturn(null);

        assertThatThrownBy(() -> service.assign(KEY, new ExamAssignRequest("701")))
                .isInstanceOf(BizException.class)
                .extracting(ex -> ((BizException) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
        verify(aiStructuredPort, never()).invoke(anyString(), anyString(), any());
    }

    private void stubReadyTask() {
        when(executionMapper.selectOne(any())).thenReturn(execution());
        when(queueMapper.selectOne(any())).thenReturn(queue());
        when(technologyMapper.selectById(21L)).thenReturn(technology());
    }

    private void stubCandidates() {
        TechEquipmentRel rel1 = rel(11L);
        TechEquipmentRel rel2 = rel(12L);
        when(relMapper.selectList(any())).thenReturn(List.of(rel1, rel2));
        when(equipmentMapper.selectById(11L)).thenReturn(equipment(11L, "EQ-01"));
        when(equipmentMapper.selectById(12L)).thenReturn(equipment(12L, "EQ-02"));
        when(queueMapper.selectCount(any())).thenReturn(3L, 1L, 3L, 1L);
    }

    private static ExamExecution execution() {
        ExamExecution execution = new ExamExecution();
        execution.setId(1L);
        execution.setExamOrderId(7001L);
        execution.setExamRequestId(701L);
        execution.setRegistrationId(1001L);
        execution.setPatientId(88L);
        execution.setMedicalTechnologyId(21L);
        execution.setExamState("CHECKED_IN");
        execution.setCancelled(false);
        return execution;
    }

    private static ExamQueue queue() {
        ExamQueue queue = new ExamQueue();
        queue.setId(2L);
        queue.setExamRequestId(701L);
        queue.setQueueState("WAITING");
        return queue;
    }

    private static MedicalTechnology technology() {
        MedicalTechnology technology = new MedicalTechnology();
        technology.setId(21L);
        technology.setEnabled(true);
        technology.setRequiredEquipType("CT");
        technology.setDepartmentId(20L);
        technology.setTechType("CHECK");
        return technology;
    }

    private static TechEquipmentRel rel(long equipmentId) {
        TechEquipmentRel rel = new TechEquipmentRel();
        rel.setMedicalTechnologyId(21L);
        rel.setEquipmentId(equipmentId);
        rel.setEnabled(true);
        return rel;
    }

    private static MedicalEquipment equipment(long id, String code) {
        MedicalEquipment equipment = new MedicalEquipment();
        equipment.setId(id);
        equipment.setEquipCode(code);
        equipment.setEquipType("CT");
        equipment.setEquipState("IDLE");
        equipment.setOnDuty(true);
        equipment.setEnabled(true);
        equipment.setDepartmentId(20L);
        return equipment;
    }
}
