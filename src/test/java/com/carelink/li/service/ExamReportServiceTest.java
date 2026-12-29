package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.controller.ExamReportController;
import com.carelink.li.config.InternalServiceAuth;
import com.carelink.li.dto.ExamReport.*;
import com.carelink.li.entity.ExamExecution;
import com.carelink.li.entity.ExamQueue;
import com.carelink.li.mapper.ExamReportMapper;
import com.carelink.li.port.ExamReportClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExamReportServiceTest {
    private final ExamExecution task = new ExamExecution();
    private final ExamQueue queue = new ExamQueue();
    private final ExamReportMapper mapper = mock(ExamReportMapper.class);
    private final ExamReportService service = new ExamReportService(mapper, null, null, null, null, null,
            mock(PlatformTransactionManager.class));
    private final ReadScope scope = new ReadScope(11,88);

    @BeforeEach
    void setup() {
        task.setExamRequestId(101L);
        task.setExamOrderId(1L);
        task.setRegistrationId(11L);
        task.setPatientId(88L);
        task.setExamType("CHECK");
        task.setExamState("ASSIGNED");
        task.setPayStatus("PAID");
        task.setEquipmentId(12L);
        task.setCancelled(false);
        queue.setExamRequestId(101L);
        queue.setRegistrationId(11L);
        queue.setPatientId(88L);
        queue.setExamType("CHECK");
        queue.setEquipmentId(12L);
        queue.setCallerDoctorId(31L);
        queue.setQueueState("CALLING");
        when(mapper.find(101)).thenReturn(task);
    }

    @Test
    void onlyCallerCanStartAfterCall() {
        ExamReportService.verify(task,queue,31);
        assertEquals(403,assertThrows(BizException.class, () -> ExamReportService.verify(task,queue,32)).code());
        queue.setQueueState("WAITING");
        assertThrows(BizException.class, () -> ExamReportService.verify(task,queue,31));
    }

    @Test
    void noExecutionAfterCancellationOrRefund() {
        task.setCancelled(true);
        assertThrows(BizException.class, () -> ExamReportService.verify(task,queue,31));
        task.setCancelled(false);
        task.setPayStatus("REFUNDED");
        assertThrows(BizException.class, () -> ExamReportService.verify(task,queue,31));
    }

    @Test
    void rejectEquipmentAndPatientMismatch() {
        queue.setEquipmentId(13L);
        assertThrows(BizException.class, () -> ExamReportService.verify(task,queue,31));
        queue.setEquipmentId(12L);
        queue.setPatientId(89L);
        assertThrows(BizException.class, () -> ExamReportService.verify(task,queue,31));
    }

    @Test
    void onlyExecutorMayComplete() {
        task.setExamState("EXECUTING");
        queue.setQueueState("SERVING");
        task.setExecutorDoctorId(31L);
        ExamReportService.verify(task,queue,31);
        task.setExecutorDoctorId(32L);
        assertThrows(BizException.class, () -> ExamReportService.verify(task,queue,31));
    }

    @ParameterizedTest
    @ValueSource(strings={"PAID","CHECKED_IN","ASSIGNED","EXECUTING","CANCELLED"})
    void pendingDoesNotExposeDrafts(String state) {
        task.setExamState(state);
        task.setExamResult("draft");
        task.setResultFileId(9001L);
        task.setFinishTime(Instant.now());
        var view = service.result(scope,101);
        assertTrue(view.pending());
        assertNull(view.examResult());
        assertNull(view.resultFileId());
        assertNull(view.finishTime());
    }

    @Test
    void completeNeedsRealFileAndResult() {
        task.setExamState("DONE");
        assertThrows(BizException.class, () -> View.of(task));
        task.setExamResult("test");
        task.setResultFileId(9001L);
        task.setExecutorDoctorId(31L);
        task.setFinishTime(Instant.parse("2026-12-21T08:00:00Z"));
        var view = View.of(task);
        assertFalse(view.pending());
        assertEquals("9001",view.resultFileId());
        assertEquals("101",view.examRequestId());
        var payload = ExamReportClient.payload(task);
        assertEquals(Set.of("examState","equipmentId","assignReason","examResult","resultFileId",
                "finishTime","executorDoctorId"),payload.keySet());
        assertEquals("2026-12-21T08:00:00Z",payload.get("finishTime"));
    }

    @Test
    void resultRequiresMatchingPatientAndRegistration() {
        assertThrows(BizException.class, () -> service.result(new ReadScope(11,89),101));
        assertThrows(BizException.class, () -> service.result(new ReadScope(12,88),101));
        assertThrows(BizException.class, () -> service.list(scope,12,"CHECK"));
        assertThrows(BizException.class, () -> service.result(scope,102));
    }

    @Test
    void separateListsAndRequireServiceAndScope() {
        String token = UUID.randomUUID().toString();
        var request = new org.springframework.mock.web.MockHttpServletRequest();
        var api = new ExamReportController(service, new ExamReadGrant("", ""), new InternalServiceAuth(token));
        assertEquals(401,assertThrows(BizException.class, () -> api.one(null,request,"101")).code());
        assertEquals(403,assertThrows(BizException.class, () -> api.one(token,request,"101")).code());
        when(mapper.list(11,88,"CHECK")).thenReturn(List.of(task));
        assertEquals(1,service.list(scope,11,"CHECK").size());
        assertTrue(service.list(scope,11,"INSPECTION").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings={""," ","0","9223372036854775808","abc"})
    void fileIdMustBePositiveBigint(String file) {
        assertThrows(BizException.class, () -> new Submit("101","test",file,"31").validate());
    }

    @Test
    void noBlankOrOversizedResult() {
        assertThrows(BizException.class, () -> new Submit("101"," ","9001","31").validate());
        assertThrows(BizException.class, () -> new Submit("101","检".repeat(22000),"9001","31").validate());
    }
}
