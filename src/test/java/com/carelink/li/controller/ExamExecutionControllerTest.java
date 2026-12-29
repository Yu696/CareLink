package com.carelink.li.controller;

import com.carelink.li.common.GlobalExceptionHandler;
import com.carelink.li.common.TraceFilter;
import com.carelink.li.config.InternalServiceAuth;
import com.carelink.li.entity.*;
import com.carelink.li.mapper.*;
import com.carelink.li.service.ExamExecutionService;
import com.carelink.li.service.IdempotencyService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ExamExecutionControllerTest {
    private static final String PATH = "/internal/li/v1/exam-executions";
    private static final String CANCEL = PATH + "/7001/cancel";
    private static final String ORDER = """
            {"examOrderId":"7001","examOrderNo":"EO1","registrationId":"1001","patientId":"88",
             "doctorId":"10","payOrderNo":"PAY1","payStatus":"PAID","items":[
             {"examRequestId":"701","medicalTechnologyId":"21","examType":"INSPECTION",
              "requestInfo":"排查感染","itemName":"血常规","itemPrice":25.00,"quantity":1}]}
            """;
    private static final String STOP = """
            {"examRequestIds":["701"],"reason":"取消申请"}
            """;
    private final String token = UUID.randomUUID().toString();
    private final ExamExecutionMapper executions = mock(ExamExecutionMapper.class);
    private final MedicalTechnologyMapper catalog = mock(MedicalTechnologyMapper.class);
    private final ExamTaskLockMapper locks = mock(ExamTaskLockMapper.class);
    private final IdempotencyRecordMapper records = mock(IdempotencyRecordMapper.class);
    private final IdempotencyService idempotency = new IdempotencyService(records, new ObjectMapper());
    private final ExamExecutionService service = new ExamExecutionService(executions, catalog, locks, idempotency);
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.standaloneSetup(new ExamExecutionController(service, new InternalServiceAuth(token)))
                .setControllerAdvice(new GlobalExceptionHandler()).addFilters(new TraceFilter())
                .defaultRequest(post("/").contentType("application/json").header("X-Service-Token", token)
                        .header("Idempotency-Key", "test")).build();
        when(locks.lock(anyString(), anyString())).thenAnswer(invocation ->
                new ExamTaskLockMapper.Guard(Long.parseLong(invocation.getArgument(1, String.class)),
                        idempotency.hash("7001"), false));
        when(locks.markStopped(anyLong())).thenReturn(1);
    }

    @Test
    void paidSnapshot() throws Exception {
        var tech = new MedicalTechnology();
        tech.setTechType("INSPECTION");
        tech.setTechPrice(new BigDecimal("29.00"));
        when(catalog.selectById(21L)).thenReturn(tech);
        when(executions.insert(any(ExamExecution.class))).thenReturn(1);
        mvc.perform(post(PATH).content(ORDER)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.examOrderId").value("7001"))
                .andExpect(jsonPath("$.data.acceptedRequestIds[0]").value("701"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
        verify(executions).insert(argThat((ExamExecution row) -> row.getOrderingDoctorId() == 10L
                && row.getExamRequestId() == 701L && "PAID".equals(row.getExamState())
                && row.getItemPrice().equals(new BigDecimal("25.00"))));
        verify(locks, never()).queue(anyLong());
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING_PAYMENT", "CLOSED", "REFUNDED"})
    void rejectUnpaid(String state) throws Exception {
        mvc.perform(post(PATH).content(ORDER.replace("PAID", state))).andExpect(status().isUnprocessableEntity());
        verifyNoInteractions(locks, executions);
    }

    @Test
    void rejectUnknownProject() throws Exception {
        mvc.perform(post(PATH).content(ORDER)).andExpect(status().isNotFound());
        verifyNoInteractions(executions);
    }

    @Test
    void requireIdentityAndKey() throws Exception {
        for (String path : List.of(PATH, CANCEL)) {
            String json = path.equals(PATH) ? ORDER : STOP;
            mvc.perform(post(path).header("X-Service-Token", "wrong").content(json))
                    .andExpect(status().isUnauthorized());
            for (String key : List.of(" ", "x".repeat(65))) {
                mvc.perform(post(path).header("Idempotency-Key", key).content(json)).andExpect(status().isBadRequest());
            }
        }
        verifyNoInteractions(records, locks, executions);
    }

    @Test
    void rejectMalformedFields() throws Exception {
        for (String json : List.of(ORDER.replace("\"701\"", "701"), ORDER.replace("25.00", "25.001"),
                ORDER.replace("排查感染", ""), ORDER.replace("7001", "9223372036854775808"),
                ORDER.replace("quantity\":1", "quantity\":0"))) {
            mvc.perform(post(PATH).content(json)).andExpect(status().isBadRequest());
        }
        for (String json : List.of(STOP.replace("\"701\"", "701"), STOP.replace("\"701\"", "\"701\",\"701\""),
                STOP.replace("取消申请", " "))) {
            mvc.perform(post(CANCEL).content(json)).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(locks, executions);
    }

    @Test
    void cancellationBeforeDelivery() throws Exception {
        mvc.perform(post(CANCEL).content(STOP)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("STOPPED"))
                .andExpect(jsonPath("$.data.stoppedRequestIds[0]").value("701"));
        verify(locks).markStopped(7001L);
        verify(locks).markStopped(701L);
        when(locks.lock("LI-EXAM-ITEM", "701")).thenReturn(
                new ExamTaskLockMapper.Guard(701L, idempotency.hash("7001"), true));
        mvc.perform(post(PATH).content(ORDER)).andExpect(status().isConflict());
        verifyNoInteractions(executions);
    }

    private ExamExecution row(long id, String state) {
        var row = new ExamExecution();
        row.setExamRequestId(id);
        row.setId(id);
        row.setExamState(state);
        return row;
    }

    @ParameterizedTest
    @ValueSource(strings = {"EXECUTING", "DONE"})
    void checkEntireOrderBeforeWriting(String state) throws Exception {
        when(locks.executions(7001L)).thenReturn(List.of(row(701, "ASSIGNED"), row(702, state)));
        mvc.perform(post(CANCEL).content(STOP.replace("\"701\"", "\"701\",\"702\"")))
                .andExpect(status().isConflict());
        verify(locks, never()).cancel(anyLong(), anyString());
        verify(locks, never()).markStopped(anyLong());
    }

    @ParameterizedTest
    @ValueSource(strings = {"WAITING", "CALLING", "SERVING", "DONE"})
    void queueState(String state) throws Exception {
        when(locks.executions(7001L)).thenReturn(List.of(row(701, "ASSIGNED")));
        var queue = new ExamQueue();
        queue.setId(99L);
        queue.setQueueState(state);
        when(locks.queue(701L)).thenReturn(queue);
        if ("WAITING".equals(state) || "CALLING".equals(state)) {
            when(locks.cancel(701L, "取消申请")).thenReturn(1);
            when(locks.stopQueue(99L)).thenReturn(1);
            mvc.perform(post(CANCEL).content(STOP)).andExpect(status().isOk());
            verify(locks).stopQueue(99L);
        } else {
            mvc.perform(post(CANCEL).content(STOP)).andExpect(status().isConflict());
            verify(locks, never()).cancel(anyLong(), anyString());
        }
    }
}
