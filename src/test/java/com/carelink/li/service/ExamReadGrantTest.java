package com.carelink.li.service;

import com.carelink.li.common.GlobalExceptionHandler;
import com.carelink.li.common.TraceFilter;
import com.carelink.li.config.InternalServiceAuth;
import com.carelink.li.controller.ExamReportController;
import com.carelink.li.dto.ExamReport.ReadScope;
import com.carelink.li.entity.ExamExecution;
import com.carelink.li.mapper.ExamReportMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;

import java.nio.file.Path;
import java.time.*;
import java.util.List;
import java.util.Properties;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ExamReadGrantTest {
    private static final String REPORTS = "/internal/li/v1/exam-reports?registrationId=11";
    private static final String LABS = "/internal/li/v1/lis-results?registrationId=11";
    private static final String ONE = "/internal/li/v1/exam-requests/101/result";
    private static final String HEADER = "X-CareLink-Grant";
    private final ExamReportMapper mapper = mock(ExamReportMapper.class);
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
        var service = new ExamReportService(mapper, null, null, null, null, null,
                mock(PlatformTransactionManager.class));
        mvc = MockMvcBuilders.standaloneSetup(new ExamReportController(service, grants, new InternalServiceAuth("synthetic")))
                .setControllerAdvice(new GlobalExceptionHandler()).addFilters(new TraceFilter()).build();
    }

    private MockHttpServletRequestBuilder read(String path, String name) {
        return get(path).header("X-Service-Token", "synthetic").header(HEADER, samples.getProperty(name))
                .header("X-Request-Id", "exam-test-" + name);
    }

    private ExamExecution completed(String type) {
        var task = new ExamExecution();
        task.setExamRequestId(101L);
        task.setExamOrderId(1L);
        task.setRegistrationId(11L);
        task.setPatientId(88L);
        task.setExamType(type);
        task.setExamState("DONE");
        task.setExamResult("synthetic result");
        task.setFinishTime(Instant.ofEpochSecond(1700000000));
        task.setResultFileId(9001L);
        return task;
    }

    @Test
    void readsActualFieldsForAllRoutesAndScopesQueries() throws Exception {
        var item = completed("CHECK");
        when(mapper.list(11,88,"CHECK")).thenReturn(List.of(item));
        when(mapper.list(11,88,"INSPECTION")).thenReturn(List.of(completed("INSPECTION")));
        when(mapper.find(101)).thenReturn(item);
        mvc.perform(read(REPORTS,"valid")).andExpect(status().isOk())
                .andExpect(request().attribute("examReadScope",new ReadScope(11,88)))
                .andExpect(jsonPath("$.data[0].examResult").value("synthetic result"));
        mvc.perform(read(LABS,"valid")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].examType").value("INSPECTION"));
        mvc.perform(read(ONE,"valid")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.resultFileId").value("9001"));
        mvc.perform(read(REPORTS,"patient")).andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
        verify(mapper).list(11,89,"CHECK");
    }

    @ParameterizedTest
    @ValueSource(strings={"issuer","audience","scope","future","expired","longLife","actor","numeric","algorithm","early"})
    void rejectsInvalidClaims(String name) throws Exception {
        mvc.perform(read(REPORTS,name)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403)).andExpect(jsonPath("$.traceId").value("exam-test-"+name));
        verifyNoInteractions(mapper);
    }

    @ParameterizedTest
    @ValueSource(strings={"noKid", "wrongKid", "blankKid", "blankSub", "emptySub", "numberSub",
            "missingSub", "badPatient", "badRegistration", "numberRegistration"})
    void rejectsInvalidKeyIdOrIdentityBeforeReading(String name) throws Exception {
        for (String path : List.of(REPORTS, LABS, ONE)) {
            mvc.perform(read(path, name)).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(403));
        }
        verifyNoInteractions(mapper);
    }

    @Test
    void acceptsNonNumericAccountWithMatchingKeyId() throws Exception {
        when(mapper.find(101)).thenReturn(completed("CHECK"));
        mvc.perform(read(ONE, "account")).andExpect(status().isOk())
                .andExpect(request().attribute("examReadScope", new ReadScope(11, 88)))
                .andExpect(jsonPath("$.data.examResult").value("synthetic result"));
    }

    @Test
    void deniesWrongTarget() throws Exception {
        when(mapper.find(101)).thenReturn(completed("CHECK"));
        mvc.perform(read(LABS,"registration")).andExpect(status().isForbidden());
        mvc.perform(read(ONE,"patient")).andExpect(status().isNotFound());
        mvc.perform(read(ONE,"registration")).andExpect(status().isNotFound());
    }

    @Test
    void requiresBothCredentialsAndIgnoresUntrustedAttributes() throws Exception {
        String valid = samples.getProperty("valid");
        String bad = valid.substring(0,valid.lastIndexOf('.')+1) +
                samples.getProperty("scope").split("\\.")[2];
        for (String path : List.of(REPORTS, LABS, ONE)) {
            mvc.perform(get(path).header(HEADER,valid)).andExpect(status().isUnauthorized());
            mvc.perform(get(path).header("X-Service-Token", "synthetic")
                    .requestAttr("examReadScope",new ReadScope(11,88))).andExpect(status().isForbidden());
            mvc.perform(get(path).header("X-Service-Token", "synthetic").header(HEADER,bad))
                    .andExpect(status().isForbidden());
            mvc.perform(read(path,"valid").header(HEADER,valid)).andExpect(status().isForbidden());
        }
        verifyNoInteractions(mapper);
    }
}
