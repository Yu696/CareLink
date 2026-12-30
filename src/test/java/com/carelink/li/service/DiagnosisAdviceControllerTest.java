package com.carelink.li.service;

import com.carelink.li.common.GlobalExceptionHandler;
import com.carelink.li.common.TraceFilter;
import com.carelink.li.config.InternalServiceAuth;
import com.carelink.li.controller.DiagnosisAdviceController;
import com.carelink.li.dto.DiagnosisAdviceResponse;
import com.carelink.li.dto.ExamReport.ReadScope;
import com.carelink.li.mapper.ExamLineMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Properties;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DiagnosisAdviceControllerTest {
    private static final String PATH = "/internal/li/v1/exam-orders/7001/diagnosis-advice";
    private static final String HEADER = "X-CareLink-Grant";
    private final DiagnosisAdviceService diagnosisAdviceService = mock(DiagnosisAdviceService.class);
    private final ExamLineMapper line = mock(ExamLineMapper.class);
    private final Properties samples = new Properties();
    private MockMvc mvc;

    @BeforeEach
    void setup() throws Exception {
        try (var in = getClass().getResourceAsStream("/exam-grant/samples.properties")) {
            samples.load(in);
        }
        var path = Path.of(getClass().getResource("/exam-grant/public.pem").toURI());
        var grants = new ExamReadGrant(path.toString(), "shen-test-01",
                Clock.fixed(Instant.ofEpochSecond(1700000100), ZoneOffset.UTC));
        mvc = MockMvcBuilders.standaloneSetup(new DiagnosisAdviceController(
                        diagnosisAdviceService, new InternalServiceAuth("synthetic"), grants, line))
                .setControllerAdvice(new GlobalExceptionHandler()).addFilters(new TraceFilter()).build();
    }

    private MockHttpServletRequestBuilder read(String name) {
        return get(PATH).header("X-Service-Token", "synthetic").header(HEADER, samples.getProperty(name))
                .header("X-Request-Id", "diag-test-" + name);
    }

    @Test
    void validGrantReadsExistingAdvice() throws Exception {
        when(line.authorizedOrder(7001L, 11L, 88L)).thenReturn(true);
        when(diagnosisAdviceService.getOrGenerate("7001"))
                .thenReturn(new DiagnosisAdviceResponse("9", "7001", "请医生复核", "血常规",
                        "NONE_KNOWN", "READY"));

        mvc.perform(read("valid"))
                .andExpect(status().isOk())
                .andExpect(request().attribute("examReadScope", new ReadScope(11, 88)))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.traceId").value("diag-test-valid"))
                .andExpect(jsonPath("$.data.adviceId").value("9"))
                .andExpect(jsonPath("$.data.examOrderId").value("7001"))
                .andExpect(jsonPath("$.data.status").value("READY"));
        verify(diagnosisAdviceService).getOrGenerate("7001");
    }

    @Test
    void missingGrantIsRejected() throws Exception {
        mvc.perform(get(PATH).header("X-Service-Token", "synthetic")
                        .requestAttr("examReadScope", new ReadScope(11, 88)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
        verifyNoInteractions(diagnosisAdviceService, line);
    }

    @Test
    void crossRegistrationGrantIsRejected() throws Exception {
        when(line.authorizedOrder(7001L, 12L, 88L)).thenReturn(false);

        mvc.perform(read("registration"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404))
                .andExpect(jsonPath("$.traceId").value("diag-test-registration"));
        verifyNoInteractions(diagnosisAdviceService);
    }

    @Test
    void missingServiceTokenIsRejected() throws Exception {
        mvc.perform(get(PATH).header(HEADER, samples.getProperty("valid")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
        verifyNoInteractions(diagnosisAdviceService, line);
    }
}
