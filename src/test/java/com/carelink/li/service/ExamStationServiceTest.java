package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.dto.ExamLine.*;
import com.carelink.li.entity.*;
import com.carelink.li.mapper.*;
import com.carelink.li.mapper.ExamLineMapper.*;
import com.carelink.li.port.ExamWorkstationClient;
import com.carelink.li.service.ExamStationService.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExamStationServiceTest {
    final ExamLineMapper line = mock(ExamLineMapper.class);
    final ExamTaskLockMapper locks = mock(ExamTaskLockMapper.class);
    final ExamStationMapper station = mock(ExamStationMapper.class);
    final ExamWorkstationClient client = mock(ExamWorkstationClient.class);
    final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    final IdempotencyService replay = new IdempotencyService(mock(IdempotencyRecordMapper.class), new ObjectMapper());
    final ExamQueueService queue = new ExamQueueService(line, locks, mock(ExamExecutionMapper.class),
            mock(ExamQueueMapper.class), client, replay, manager);
    final ExamStationService service = new ExamStationService(queue, line, station, locks,
            mock(MedicalTechnologyService.class), replay, manager, mock(ExamAssignService.class));
    final ExamQueue entry = new ExamQueue();

    ExamStationServiceTest() {
        var staff = new Staff(31,20);
        when(client.operator("auth")).thenReturn(31L);
        when(line.staff(31)).thenReturn(staff);
        when(line.lockStaff(31)).thenReturn(staff);
        when(line.lockDepartment(20)).thenReturn(35L);
        when(line.department(701)).thenReturn(20L);
        var task = new ExamExecution();
        task.setPatientId(88L);
        entry.setPatientId(88L);
        task.setExamRequestId(701L);
        task.setMedicalTechnologyId(35L);
        task.setEquipmentId(11L);
        task.setExamState("ASSIGNED");
        task.setPayStatus("PAID");
        task.setCancelled(false);
        when(locks.execution(701)).thenReturn(task);
        entry.setCallerDoctorId(31L);
        entry.setQueueNumber(1);
        entry.setEquipmentId(11L);
        entry.setQueueState("CALLING");
        when(locks.queue(701)).thenReturn(entry);
        var device = new Device(11,31,20,"IDLE","CT");
        when(line.lockDevice(11)).thenReturn(device);
        when(line.lockCandidates(35)).thenReturn(List.of(device));
        when(line.acknowledged("ASSIGNED-701")).thenReturn(1);
    }

    @ParameterizedTest
    @ValueSource(booleans={true,false})
    void onlyCallingCanRespond(boolean skip) {
        when(station.respond(701,31,skip)).thenReturn(1);
        assertEquals(skip ? "WAITING" : "CALLING", service.respond("auth","k","701",skip).queueState());
        entry.setQueueState("SERVING");
        assertThrows(BizException.class, () -> service.respond("auth","k2","701",skip));
        verify(station,times(1)).respond(701,31,skip);
    }

    @Test
    void refusesRecallWhenPatientIsBusyElsewhere() {
        when(line.busyElsewhere(88,701)).thenReturn(1);
        assertThrows(BizException.class, () -> service.respond("auth","k","701",false));
        verify(station,never()).respond(anyLong(),anyLong(),anyBoolean());
    }

    @Test
    void cannotUseOtherDoctorOrOldAcknowledgment() {
        entry.setCallerDoctorId(32L);
        assertThrows(BizException.class, () -> service.respond("auth","k","701",true));
        entry.setCallerDoctorId(31L);
        when(line.revision("701")).thenReturn("987");
        assertThrows(BizException.class, () -> service.respond("auth","k2","701",true));
        verify(line).acknowledged("ASSIGNED-701-987");
        verifyNoInteractions(station);
    }

    @Test
    void cannotLeaveDuringExamOrChangeForeignEquipment() {
        when(station.owned(11,31,20)).thenReturn(11L);
        when(station.serving(11)).thenReturn(1);
        assertThrows(BizException.class, () -> service.change("auth","a",new Change("11",Event.LEAVE)));
        assertThrows(BizException.class, () -> service.change("auth","b",new Change("12",Event.REPAIR)));
        verify(station,never()).event(anyLong(),anyString());
    }

    @Test
    void taskListUsesVerifiedScopeAndBounds() {
        service.entries("auth",View.CURRENT,"11",2,20);
        verify(station).entries(31,20,11L,"CURRENT",20,20L);
        assertThrows(BizException.class, () -> service.entries("auth",View.WAITING,null,1,101));
    }
}
