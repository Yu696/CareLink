package com.carelink.li.controller;

import com.carelink.li.common.GlobalExceptionHandler;
import com.carelink.li.common.TraceFilter;
import com.carelink.li.dto.PharmacyPaymentResponse;
import com.carelink.li.service.PharmacyPaymentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PharmacyPaymentControllerTest {

    private final PharmacyPaymentService service = mock(PharmacyPaymentService.class);
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.standaloneSetup(new PharmacyPaymentController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new TraceFilter())
                .build();
    }

    @Test
    void returnsCurrentPaymentStatusForPrescriptionAndOrder() throws Exception {
        when(service.getPaymentStatus("RX1", "PAY1"))
                .thenReturn(new PharmacyPaymentResponse("RX1", "PAY1", "PAID"));

        mvc.perform(get("/api/li/v1/pharmacy-payments/status")
                        .param("prescriptionNo", "RX1")
                        .param("payOrderNo", "PAY1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.prescriptionNo").value("RX1"))
                .andExpect(jsonPath("$.data.payOrderNo").value("PAY1"))
                .andExpect(jsonPath("$.data.payStatus").value("PAID"));

        verify(service).getPaymentStatus("RX1", "PAY1");
    }
}
