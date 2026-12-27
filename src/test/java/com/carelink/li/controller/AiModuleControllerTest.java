package com.carelink.li.controller;

import com.carelink.li.dto.DiagnosisAdviceResponse;
import com.carelink.li.dto.ExamAssignRequest;
import com.carelink.li.dto.ExamAssignResponse;
import com.carelink.li.service.DiagnosisAdviceService;
import com.carelink.li.service.ExamAssignService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"DB_PASSWORD=unit-test-only"})
@AutoConfigureMockMvc
class AiModuleControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private ExamAssignService examAssignService;
    @MockBean
    private DiagnosisAdviceService diagnosisAdviceService;

    @Test
    void assignReturnsUnifiedEnvelope() throws Exception {
        when(examAssignService.assign(eq("assign-key"), any(ExamAssignRequest.class)))
                .thenReturn(new ExamAssignResponse("701", "7001", "12", "EQ-02", "候选设备中负载最低",
                        "ASSIGNED", true));

        mockMvc.perform(post("/api/li/v1/exam-queue/assign")
                        .header("Idempotency-Key", "assign-key")
                        .header("X-Request-Id", "trace-assign")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"examRequestId\":\"701\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.traceId").value("trace-assign"))
                .andExpect(jsonPath("$.data.equipmentRef").value("EQ-02"))
                .andExpect(jsonPath("$.data.examState").value("ASSIGNED"));
    }

    @Test
    void diagnosisAdviceReturnsUnifiedEnvelope() throws Exception {
        when(diagnosisAdviceService.getOrGenerate("7001"))
                .thenReturn(new DiagnosisAdviceResponse("9", "7001", "请医生复核", "血常规",
                        "NONE_KNOWN", "READY"));

        mockMvc.perform(get("/internal/li/v1/exam-orders/7001/diagnosis-advice")
                        .header("X-Request-Id", "trace-diag"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.adviceId").value("9"))
                .andExpect(jsonPath("$.data.status").value("READY"));
    }
}
