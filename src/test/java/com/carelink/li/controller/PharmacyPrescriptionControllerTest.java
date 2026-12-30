package com.carelink.li.controller;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.common.GlobalExceptionHandler;
import com.carelink.li.common.TraceFilter;
import com.carelink.li.dto.OutpatientPrescriptionView;
import com.carelink.li.service.PharmacyPrescriptionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PharmacyPrescriptionControllerTest {

    private final PharmacyPrescriptionService service = mock(PharmacyPrescriptionService.class);
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.standaloneSetup(new PharmacyPrescriptionController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new TraceFilter())
                .build();
    }

    @Test
    void returnsOutpatientPrescriptionWithItems() throws Exception {
        when(service.get("RX1")).thenReturn(new OutpatientPrescriptionView("RX1", "101",
                "测试门诊医生", "30", "内科门诊", "急性扁桃体炎", "CHECKED_IN",
                List.of(new OutpatientPrescriptionView.Item("10001", "5", "阿莫西林胶囊",
                        "口服，每次 0.5g，每日 3 次", new BigDecimal("2"),
                        new BigDecimal("18.50"), new BigDecimal("37.00")))));

        mvc.perform(get("/api/li/v1/pharmacy-queue/prescriptions/RX1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.prescriptionNo").value("RX1"))
                .andExpect(jsonPath("$.data.doctorName").value("测试门诊医生"))
                .andExpect(jsonPath("$.data.departmentName").value("内科门诊"))
                .andExpect(jsonPath("$.data.items[0].drugName").value("阿莫西林胶囊"))
                .andExpect(jsonPath("$.data.items[0].drugNumber").value(2))
                .andExpect(jsonPath("$.data.items[0].drugUsage").value("口服，每次 0.5g，每日 3 次"));

        verify(service).get("RX1");
    }

    @Test
    void missingPrescriptionIsMappedToUnified404() throws Exception {
        when(service.get("missing"))
                .thenThrow(new BizException(ErrorCode.NOT_FOUND, "处方不存在: missing"));

        mvc.perform(get("/api/li/v1/pharmacy-queue/prescriptions/missing"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404))
                .andExpect(jsonPath("$.message").value("处方不存在: missing"));
    }
}
