package com.carelink.li.controller;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.common.GlobalExceptionHandler;
import com.carelink.li.common.TraceFilter;
import com.carelink.li.dto.PayerAccountView;
import com.carelink.li.service.PharmacyPayerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PharmacyPayerControllerTest {

    private final PharmacyPayerService service = mock(PharmacyPayerService.class);
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.standaloneSetup(new PharmacyPayerController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new TraceFilter())
                .build();
    }

    @Test
    void returnsAutoMatchedPayerAccount() throws Exception {
        when(service.resolve("RX1"))
                .thenReturn(new PayerAccountView("RX1", "8001", "REGISTRATION", true));

        mvc.perform(get("/api/li/v1/pharmacy-payments/payer-account").param("prescriptionNo", "RX1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.prescriptionNo").value("RX1"))
                .andExpect(jsonPath("$.data.payerUserId").value("8001"))
                .andExpect(jsonPath("$.data.source").value("REGISTRATION"))
                .andExpect(jsonPath("$.data.available").value(true));

        verify(service).resolve("RX1");
    }

    @Test
    void returnsUnavailableWhenNoPayerAccountCanBeMatched() throws Exception {
        when(service.resolve("RX1"))
                .thenReturn(new PayerAccountView("RX1", null, null, false));

        mvc.perform(get("/api/li/v1/pharmacy-payments/payer-account").param("prescriptionNo", "RX1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.available").value(false))
                .andExpect(jsonPath("$.data.payerUserId").value(nullValue()));
    }

    @Test
    void missingPrescriptionNoIsMappedToUnified400() throws Exception {
        when(service.resolve(null)).thenThrow(new BizException(ErrorCode.INVALID, "prescriptionNo 不能为空"));

        mvc.perform(get("/api/li/v1/pharmacy-payments/payer-account"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("prescriptionNo 不能为空"));
    }
}
