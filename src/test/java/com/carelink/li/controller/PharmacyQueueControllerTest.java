package com.carelink.li.controller;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.PharmacyQueueEnqueueRequest;
import com.carelink.li.dto.PharmacyQueueEntryView;
import com.carelink.li.dto.PharmacyQueueListResponse;
import com.carelink.li.dto.PharmacyWaitingCandidatePage;
import com.carelink.li.dto.PharmacyWaitingCandidateView;
import com.carelink.li.service.PharmacyQueueService;
import com.carelink.li.service.PharmacyWaitingListService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"DB_PASSWORD=unit-test-only"})
@AutoConfigureMockMvc
class PharmacyQueueControllerTest {

    private static final String PRESCRIPTION_NO = "CF20261221001";
    private static final String BASE = "/api/li/v1/pharmacy-queue";
    private static final Instant CHECK_IN = Instant.parse("2026-12-21T08:10:00Z");

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private PharmacyQueueService pharmacyQueueService;

    @MockBean
    private PharmacyWaitingListService pharmacyWaitingListService;

    @Test
    void waitingCandidatesComeFromShenCheckInsAndMarkLocalQueueState() throws Exception {
        when(pharmacyWaitingListService.list(1, 20)).thenReturn(new PharmacyWaitingCandidatePage(
                List.of(new PharmacyWaitingCandidateView(PRESCRIPTION_NO, "1001", "88", "演示患者",
                        CHECK_IN, "CHECKED_IN", false, null)), 1, 20, 1));

        mockMvc.perform(get(BASE + "/candidates"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.size").value(20))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].prescriptionNo").value(PRESCRIPTION_NO))
                .andExpect(jsonPath("$.data.items[0].patientName").value("演示患者"))
                .andExpect(jsonPath("$.data.items[0].enqueued").value(false));

        verify(pharmacyWaitingListService).list(1, 20);
    }

    @Test
    void waitingCandidatesUnavailableIsMappedTo503() throws Exception {
        when(pharmacyWaitingListService.list(1, 20))
                .thenThrow(new BizException(ErrorCode.UNAVAILABLE, "沈组待入队处方列表适配器尚未配置"));

        mockMvc.perform(get(BASE + "/candidates"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value(503));
    }

    @Test
    void enqueueAcceptsIdempotencyHeaderAndJsonBody() throws Exception {
        when(pharmacyQueueService.enqueue(eq("key-0001"), any(PharmacyQueueEnqueueRequest.class)))
                .thenReturn(waitingView());

        mockMvc.perform(post(BASE + "/enqueue")
                        .header("Idempotency-Key", "key-0001")
                        .header("X-Request-Id", "trace-enqueue-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prescriptionNo\":\"CF20261221001\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.traceId").value("trace-enqueue-1"))
                .andExpect(jsonPath("$.data.id").value("10"))
                .andExpect(jsonPath("$.data.prescriptionNo").value(PRESCRIPTION_NO))
                .andExpect(jsonPath("$.data.registrationId").value("1001"))
                .andExpect(jsonPath("$.data.patientId").value("88"))
                .andExpect(jsonPath("$.data.queueNumber").value(3))
                .andExpect(jsonPath("$.data.queueState").value("WAITING"))
                .andExpect(jsonPath("$.data.checkInTime").value("2026-12-21T08:10:00Z"))
                .andExpect(jsonPath("$.data.callTime").value(nullValue()))
                .andExpect(jsonPath("$.data.pharmacistId").value(nullValue()));

        verify(pharmacyQueueService).enqueue(eq("key-0001"),
                org.mockito.ArgumentMatchers.argThat(r -> r != null && PRESCRIPTION_NO.equals(r.prescriptionNo())));
    }

    @Test
    void enqueueWithoutIdempotencyHeaderIsMappedTo400() throws Exception {
        when(pharmacyQueueService.enqueue(isNull(), any(PharmacyQueueEnqueueRequest.class)))
                .thenThrow(new BizException(ErrorCode.INVALID, "Idempotency-Key 必填且长度需为 1～64"));

        mockMvc.perform(post(BASE + "/enqueue")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prescriptionNo\":\"CF20261221001\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("Idempotency-Key 必填且长度需为 1～64"))
                .andExpect(jsonPath("$.data").value(nullValue()));
    }

    @Test
    void enqueueMissingPrescriptionNoIsMappedTo400() throws Exception {
        when(pharmacyQueueService.enqueue(eq("key-0002"), any(PharmacyQueueEnqueueRequest.class)))
                .thenThrow(new BizException(ErrorCode.INVALID, "prescriptionNo 不能为空"));

        mockMvc.perform(post(BASE + "/enqueue")
                        .header("Idempotency-Key", "key-0002")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("prescriptionNo 不能为空"));
    }

    @Test
    void enqueueNotCheckedInIsMappedTo422() throws Exception {
        when(pharmacyQueueService.enqueue(eq("key-0003"), any(PharmacyQueueEnqueueRequest.class)))
                .thenThrow(new BizException(ErrorCode.UNPROCESSABLE, "患者未完成药房签到，不能入队"));

        mockMvc.perform(post(BASE + "/enqueue")
                        .header("Idempotency-Key", "key-0003")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prescriptionNo\":\"CF20261221001\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value(422))
                .andExpect(jsonPath("$.message").value("患者未完成药房签到，不能入队"));
    }

    @Test
    void listWithoutStatePassesNullAndReturnsItems() throws Exception {
        when(pharmacyQueueService.list(null)).thenReturn(new PharmacyQueueListResponse(List.of(waitingView())));

        mockMvc.perform(get(BASE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].queueState").value("WAITING"))
                .andExpect(jsonPath("$.data.items[0].queueNumber").value(3))
                .andExpect(jsonPath("$.data.items[0].patientId").value("88"));

        verify(pharmacyQueueService).list(null);
    }

    @Test
    void listWithStatePassesFilterAndReturnsCallingItem() throws Exception {
        Instant callTime = Instant.parse("2026-12-21T08:20:00Z");
        PharmacyQueueEntryView calling = new PharmacyQueueEntryView("11", PRESCRIPTION_NO, "1001", "88", 3,
                "CALLING", CHECK_IN, callTime, "41", null, CHECK_IN, callTime);
        when(pharmacyQueueService.list("CALLING")).thenReturn(new PharmacyQueueListResponse(List.of(calling)));

        mockMvc.perform(get(BASE).param("queueState", "CALLING"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].queueState").value("CALLING"))
                .andExpect(jsonPath("$.data.items[0].pharmacistId").value("41"))
                .andExpect(jsonPath("$.data.items[0].callTime").value("2026-12-21T08:20:00Z"));

        verify(pharmacyQueueService).list("CALLING");
    }

    @Test
    void listWithUnknownStateIsMappedTo400() throws Exception {
        when(pharmacyQueueService.list("UNKNOWN"))
                .thenThrow(new BizException(ErrorCode.INVALID, "queueState 不合法，可选 WAITING/CALLING/SERVING/DONE"));

        mockMvc.perform(get(BASE).param("queueState", "UNKNOWN"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void callAcceptsIdempotencyHeaderAndDoctorId() throws Exception {
        Instant callTime = Instant.parse("2026-12-21T08:20:00Z");
        PharmacyQueueEntryView called = new PharmacyQueueEntryView("11", PRESCRIPTION_NO, "1001", "88", 3,
                "CALLING", CHECK_IN, callTime, "41", null, CHECK_IN, callTime);
        when(pharmacyQueueService.call(eq("call-key-1"), any(com.carelink.li.dto.PharmacyQueueCallRequest.class)))
                .thenReturn(called);

        mockMvc.perform(post(BASE + "/call")
                        .header("Idempotency-Key", "call-key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"doctorId\":\"41\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.queueState").value("CALLING"))
                .andExpect(jsonPath("$.data.pharmacistId").value("41"))
                .andExpect(jsonPath("$.data.callTime").value("2026-12-21T08:20:00Z"));

        verify(pharmacyQueueService).call(eq("call-key-1"),
                org.mockito.ArgumentMatchers.argThat(r -> r != null && "41".equals(r.doctorId())));
    }

    @Test
    void callWithUnqualifiedOrOffDutyPharmacistIsMappedTo403() throws Exception {
        when(pharmacyQueueService.call(eq("call-key-2"), any(com.carelink.li.dto.PharmacyQueueCallRequest.class)))
                .thenThrow(new BizException(ErrorCode.FORBIDDEN, "药师当前未在岗: 42"));

        mockMvc.perform(post(BASE + "/call")
                        .header("Idempotency-Key", "call-key-2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"doctorId\":\"42\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("药师当前未在岗: 42"))
                .andExpect(jsonPath("$.data").value(nullValue()));
    }

    @Test
    void callWithNoWaitingPrescriptionIsMappedTo409() throws Exception {
        when(pharmacyQueueService.call(eq("call-key-3"), any(com.carelink.li.dto.PharmacyQueueCallRequest.class)))
                .thenThrow(new BizException(ErrorCode.CONFLICT, "当前没有等待叫号的候药处方"));

        mockMvc.perform(post(BASE + "/call")
                        .header("Idempotency-Key", "call-key-3")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"doctorId\":\"41\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(409))
                .andExpect(jsonPath("$.message").value("当前没有等待叫号的候药处方"));
    }

    @Test
    void malformedCallJsonIsMappedTo400() throws Exception {
        mockMvc.perform(post(BASE + "/call")
                        .header("Idempotency-Key", "call-key-4")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"doctorId\":"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("请求参数有误"));
    }

    private static PharmacyQueueEntryView waitingView() {
        return new PharmacyQueueEntryView("10", PRESCRIPTION_NO, "1001", "88", 3, "WAITING",
                CHECK_IN, null, null, null, CHECK_IN, CHECK_IN);
    }
}
