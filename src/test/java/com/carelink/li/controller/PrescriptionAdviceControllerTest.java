package com.carelink.li.controller;

import com.carelink.li.dto.PrescriptionAdviceRequest;
import com.carelink.li.dto.PrescriptionAdviceResponse;
import com.carelink.li.service.PrescriptionAdviceService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"DB_PASSWORD=unit-test-only", "CARELINK_LI_INBOUND_SERVICE_TOKEN=advice-test-token"})
@AutoConfigureMockMvc
class PrescriptionAdviceControllerTest {

    private static final String SERVICE_TOKEN = "advice-test-token";

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private PrescriptionAdviceService prescriptionAdviceService;

    @Test
    void adviseRequiresServiceTokenAndReturnsAdvice() throws Exception {
        when(prescriptionAdviceService.advise(eq("advice-1"), any(PrescriptionAdviceRequest.class)))
                .thenReturn(new PrescriptionAdviceResponse("1001", "88", "10", "PASS",
                        "请医生确认后保存", List.of(), "NONE_KNOWN", true, false, true, List.of()));

        mockMvc.perform(post("/internal/li/v1/prescription-advice")
                        .header("X-Service-Token", SERVICE_TOKEN)
                        .header("Idempotency-Key", "advice-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"registrationId":"1001","patientId":"88","doctorId":"10",
                                 "diagnosis":"急性咽炎","items":[{"drugId":"5","drugUsage":"每日3次","drugNumber":1}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.aiSuggestion").value("PASS"))
                .andExpect(jsonPath("$.data.registrationId").value("1001"));

        verify(prescriptionAdviceService).advise(eq("advice-1"), any(PrescriptionAdviceRequest.class));
    }

    @Test
    void missingServiceTokenIsRejectedAndDoesNotCallService() throws Exception {
        mockMvc.perform(post("/internal/li/v1/prescription-advice")
                        .header("Idempotency-Key", "advice-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"registrationId\":\"1001\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("服务身份验证失败"));
        verifyNoInteractions(prescriptionAdviceService);
    }

    @Test
    void workstationLoginHeaderDoesNotReplaceServiceToken() throws Exception {
        mockMvc.perform(post("/internal/li/v1/prescription-advice")
                        .header("Authorization", "Bearer pharmacist-session")
                        .header("Idempotency-Key", "advice-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"registrationId\":\"1001\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("服务身份验证失败"));
        verifyNoInteractions(prescriptionAdviceService);
    }
}
