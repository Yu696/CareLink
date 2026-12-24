package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.DiagnosisAdviceResponse;
import com.carelink.li.dto.ref.AllergyView;
import com.carelink.li.dto.ref.EmrSummaryView;
import com.carelink.li.entity.AiDiagnosisAdvice;
import com.carelink.li.entity.ExamExecution;
import com.carelink.li.mapper.AiDiagnosisAdviceMapper;
import com.carelink.li.mapper.ExamExecutionMapper;
import com.carelink.li.port.AiStructuredPort;
import com.carelink.li.port.AllergyQueryPort;
import com.carelink.li.port.EmrSummaryPort;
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
class DiagnosisAdviceServiceTest {

    @Mock
    private ExamExecutionMapper executionMapper;
    @Mock
    private AiDiagnosisAdviceMapper adviceMapper;
    @Mock
    private AllergyQueryPort allergyQueryPort;
    @Mock
    private EmrSummaryPort emrSummaryPort;
    @Mock
    private AiStructuredPort aiStructuredPort;
    @Mock
    private AiInvokeLogService invokeLogService;

    private ObjectMapper objectMapper;
    private DiagnosisAdviceService service;

    @BeforeEach
    void setUp() {
        objectMapper = JsonMapper.builder()
                .addModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .build();
        service = new DiagnosisAdviceService(executionMapper, adviceMapper, allergyQueryPort, emrSummaryPort,
                aiStructuredPort, invokeLogService, objectMapper);
    }

    @Test
    void generatesReadyAdviceWhenAllItemsDone() {
        when(adviceMapper.selectOne(any())).thenReturn(null);
        when(executionMapper.selectList(any())).thenReturn(List.of(doneItem()));
        when(allergyQueryPort.getAllergies("88", "1001", "EXAM_DIAGNOSIS")).thenReturn(allergy("NONE_KNOWN"));
        when(emrSummaryPort.getSummary("1001")).thenReturn(summary());
        ObjectNode output = objectMapper.createObjectNode();
        output.put("diagnosisAdvice", "请医生结合复查目的核对结果。");
        output.put("evidence", "血常规-白细胞 12.3");
        output.set("missingFields", objectMapper.createArrayNode());
        when(aiStructuredPort.invoke(anyString(), eq("DIAGNOSIS"), any())).thenReturn(output);
        when(adviceMapper.insert(any(AiDiagnosisAdvice.class))).thenAnswer(invocation -> {
            AiDiagnosisAdvice advice = invocation.getArgument(0);
            advice.setId(9L);
            return 1;
        });

        DiagnosisAdviceResponse response = service.getOrGenerate("7001");

        assertThat(response.status()).isEqualTo("READY");
        assertThat(response.diagnosisAdvice()).contains("请医生结合复查目的核对结果");
        assertThat(response.allergyStatus()).isEqualTo("NONE_KNOWN");
        ArgumentCaptor<AiDiagnosisAdvice> captor = ArgumentCaptor.forClass(AiDiagnosisAdvice.class);
        verify(adviceMapper).insert(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo("READY");
    }

    @Test
    void refusesToGenerateWhenResultsIncomplete() {
        when(adviceMapper.selectOne(any())).thenReturn(null);
        ExamExecution pending = doneItem();
        pending.setExamState("EXECUTING");
        pending.setExamResult(null);
        when(executionMapper.selectList(any())).thenReturn(List.of(pending));

        assertThatThrownBy(() -> service.getOrGenerate("7001"))
                .isInstanceOf(BizException.class)
                .extracting(ex -> ((BizException) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
        verify(aiStructuredPort, never()).invoke(anyString(), anyString(), any());
    }

    @Test
    void allergyFailureMarksFailedAndDoesNotCallAi() {
        when(adviceMapper.selectOne(any())).thenReturn(null);
        when(executionMapper.selectList(any())).thenReturn(List.of(doneItem()));
        when(allergyQueryPort.getAllergies("88", "1001", "EXAM_DIAGNOSIS"))
                .thenThrow(new BizException(ErrorCode.UNAVAILABLE, "沈组过敏史接口超时"));
        when(adviceMapper.insert(any(AiDiagnosisAdvice.class))).thenAnswer(invocation -> {
            AiDiagnosisAdvice advice = invocation.getArgument(0);
            advice.setId(9L);
            return 1;
        });

        DiagnosisAdviceResponse response = service.getOrGenerate("7001");

        assertThat(response.status()).isEqualTo("FAILED");
        assertThat(response.allergyStatus()).isNull();
        verify(aiStructuredPort, never()).invoke(anyString(), anyString(), any());
        verify(emrSummaryPort, never()).getSummary(anyString());
    }

    private static ExamExecution doneItem() {
        ExamExecution item = new ExamExecution();
        item.setExamOrderId(7001L);
        item.setExamRequestId(701L);
        item.setRegistrationId(1001L);
        item.setPatientId(88L);
        item.setItemName("血常规-白细胞");
        item.setRequestInfo("复诊复查");
        item.setExamResult("12.3×10^9/L");
        item.setExamState("DONE");
        item.setCancelled(false);
        return item;
    }

    private static AllergyView allergy(String status) {
        AllergyView view = new AllergyView();
        view.setAllergyStatus(status);
        return view;
    }

    private static EmrSummaryView summary() {
        EmrSummaryView view = new EmrSummaryView();
        view.setChiefComplaint("乏力一周");
        view.setPresentIllness("无发热");
        view.setInitialDiagnosis("待查");
        return view;
    }
}
