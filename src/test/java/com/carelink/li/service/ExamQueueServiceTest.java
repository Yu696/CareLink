package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.config.InternalServiceAuth;
import com.carelink.li.dto.ExamLine.*;
import com.carelink.li.dto.ExamAssignRequest;
import com.carelink.li.dto.ExamAssignResponse;
import com.carelink.li.dto.ExamReport.ReadScope;
import com.carelink.li.entity.*;
import com.carelink.li.mapper.*;
import com.carelink.li.mapper.ExamLineMapper.*;
import com.carelink.li.port.ExamWorkstationClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExamQueueServiceTest {
    private final ExamLineMapper line = mock(ExamLineMapper.class);
    private final ExamTaskLockMapper locks = mock(ExamTaskLockMapper.class);
    private final ExamExecutionMapper executions = mock(ExamExecutionMapper.class);
    private final ExamQueueMapper queues = mock(ExamQueueMapper.class);
    private final ExamWorkstationClient client = mock(ExamWorkstationClient.class);
    private final IdempotencyService replay = new IdempotencyService(mock(IdempotencyRecordMapper.class), new ObjectMapper());
    private final ExamQueueService service = new ExamQueueService(line,
            locks, executions, queues, client, replay, mock(PlatformTransactionManager.class));
    private final ExamExecution task = new ExamExecution();
    private final ExamQueue queue = new ExamQueue();
    private final ExamWorkflowGuard guard = new ExamWorkflowGuard(service,line,locks,client,replay,
            new InternalServiceAuth("test"), new ExamReadGrant("", "", Clock.systemUTC()));
    private final Device idle = new Device(11,31,20,"IDLE","CT1");
    private final Instant checked = Instant.parse("2026-12-21T06:02:00Z");

    @BeforeEach
    void setup() {
        var staff = new Staff(31,20);
        when(client.operator("auth")).thenReturn(31L);
        when(line.staff(31)).thenReturn(staff);
        when(line.lockStaff(31)).thenReturn(staff);
        when(line.lockNumberSource()).thenReturn(21L);
        when(line.lockDepartment(20)).thenReturn(35L);
        when(line.department(701)).thenReturn(20L);
        when(client.checkIn(701,1001)).thenReturn(checked);
        task.setExamRequestId(701L);
        task.setMedicalTechnologyId(35L);
        task.setExamType("CHECK");
        task.setRegistrationId(1001L);
        task.setPatientId(88L);
        task.setPayStatus("PAID");
        task.setCancelled(false);
        task.setExamState("CHECKED_IN");
        when(executions.selectOne(any())).thenReturn(task);
        when(locks.execution(701)).thenReturn(task);
        queue.setExamRequestId(701L);
        queue.setRegistrationId(1001L);
        queue.setPatientId(88L);
        queue.setQueueNumber(1);
        queue.setQueueState("WAITING");
        when(locks.queue(701)).thenReturn(queue);
        when(client.eligible(Set.of(31L),20)).thenReturn(Set.of(31L));
    }

    @Test
    void enqueueUsesRemoteTimestamp() {
        task.setExamState("PAID");
        when(locks.queue(701)).thenReturn(null);
        when(line.nextNumber(35L,Instant.parse("2026-12-20T16:00:00Z"),Instant.parse("2026-12-21T16:00:00Z"))).thenReturn(8);
        when(line.checkIn(701)).thenReturn(1);
        when(queues.insert(any(ExamQueue.class))).thenReturn(1);
        var ticket = service.enqueue("auth","k",new Enqueue("1001","701"));
        assertEquals(8,ticket.queueNumber());
        verify(queues).insert(argThat((ExamQueue q) -> checked.equals(q.getCheckInTime()) && q.getEquipmentId()==null));
    }

    @ParameterizedTest
    @ValueSource(strings={"CANCELLED","DONE","EXECUTING"})
    void cannotRequeue(String state) {
        task.setExamState(state);
        assertThrows(BizException.class, () -> service.enqueue("auth","k",new Enqueue("1001","701")));
        verifyNoInteractions(queues);
    }

    @ParameterizedTest
    @ValueSource(strings={"BUSY","MAINTENANCE"})
    void onlyIdleMayCall(String state) {
        when(line.lockDevice(11)).thenReturn(new Device(11,31,20,state,"CT1"));
        assertThrows(BizException.class, () -> service.call("auth","k",new Call("11","31")));
        verify(line,never()).next(anyLong());
    }

    @Test
    void cannotImpersonateAnotherDoctor() {
        assertEquals(403,assertThrows(BizException.class,
                () -> service.call("auth","k",new Call("11","32"))).code());
        verify(line,never()).lockDevice(anyLong());
    }

    @Test
    void cannotCallBeforeWriteback() {
        when(line.lockDevice(11)).thenReturn(idle);
        when(line.next(11)).thenReturn(701L);
        task.setExamState("ASSIGNED");
        task.setEquipmentId(11L);
        queue.setEquipmentId(11L);
        var error = assertThrows(BizException.class, () -> service.call("auth","k",new Call("11","31")));
        assertEquals(409,error.code());
        assertTrue(error.getMessage().contains("回写尚未确认"));
        verify(line,never()).call(anyLong(),anyLong(),anyLong());
    }


    @Test
    void assignedDeviceRequiresCurrentReceiptAndQualifiedStaff() {
        when(line.lockCandidates(35)).thenReturn(List.of(idle));
        when(line.revision("701")).thenReturn("H:ALL_UNAVAILABLE",null);
        var input = new ExamAssignRequest("701");
        assertThrows(BizException.class, () -> guard.assign("auth","k",input,()->fail("待撤销不得分配")));
        when(client.eligible(Set.of(31L),20)).thenReturn(Set.of());
        assertThrows(BizException.class, () -> guard.assign("auth","k",input,()->fail("资格无效")));
        verify(line,never()).markConfirmed(anyLong(),anyString(),anyString());
    }

    @Test
    void writebackFailureDoesNotUnlockCalling() {
        when(line.lockCandidates(35)).thenReturn(List.of(idle));
        var input = new ExamAssignRequest("701");
        assertThrows(BizException.class, () -> guard.assign("auth","k",input,()->{
            throw new BizException(com.carelink.li.common.ErrorCode.UNAVAILABLE);
        }));
        verify(line,never()).markConfirmed(anyLong(),anyString(),anyString());
    }

    @Test
    void newAssignmentRecordsOnlyNewRevision() {
        when(line.lockCandidates(35)).thenReturn(List.of(idle));
        when(line.revision("701")).thenReturn("987");
        guard.assign("auth","k",new ExamAssignRequest("701"),()->{
            task.setExamState("ASSIGNED");
            task.setEquipmentId(11L);
            queue.setEquipmentId(11L);
            return new ExamAssignResponse("701","801","11","ref","ok","ASSIGNED",true);
        });
        verify(line).markConfirmed(anyLong(),eq("ASSIGNED-701-987"),anyString());
    }

    @Test
    void diagnosisAdviceRequiresServiceTokenAndReadScope() {
        var request = new MockHttpServletRequest();
        request.addHeader("X-Service-Token", "test");
        request.setAttribute("examReadScope", new ReadScope(1001L, 88L));
        when(line.authorizedOrder(7001L, 1001L, 88L)).thenReturn(true);
        assertDoesNotThrow(() -> guard.requireOrder(request, "7001"));

        var bearerOnly = new MockHttpServletRequest();
        bearerOnly.addHeader("Authorization", "Bearer test");
        bearerOnly.setAttribute("examReadScope", new ReadScope(1001L, 88L));
        assertEquals(401, assertThrows(BizException.class,
                () -> guard.requireOrder(bearerOnly, "7001")).code());

        var noGrantScope = new MockHttpServletRequest();
        noGrantScope.addHeader("X-Service-Token", "test");
        assertEquals(403, assertThrows(BizException.class,
                () -> guard.requireOrder(noGrantScope, "7001")).code());
    }
}
