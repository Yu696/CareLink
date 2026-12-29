package com.carelink.li.service;

import com.carelink.li.mapper.ExamDeskMapper.*;
import com.carelink.li.mapper.ExamLineMapper;
import com.carelink.li.port.ExamWorkstationClient;
import com.carelink.li.common.BizException;
import com.carelink.li.mapper.ExamLineMapper.TriageOperator;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.*;
import java.time.Instant;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExamTriageAuthTest {
    @Test void scopeRequiresOnDutyDoctorAndAll() {
        var queue = mock(ExamQueueService.class);
        var line = mock(ExamLineMapper.class);
        var access = new ExamTriageAuth(queue,line);
        var doctor = new ExamLineMapper.Staff(31,20);
        when(queue.viewer("auth")).thenReturn(doctor);
        assertThrows(BizException.class, () -> access.require("auth"));
        when(line.allScope(31)).thenReturn(31L);
        assertEquals(doctor,access.require("auth"));
        when(line.allScope(31)).thenReturn(null);
        assertThrows(BizException.class, () -> access.require("auth"));
    }

    @Test void completeBillRequiresEveryReceiptAndLatestTime() {
        var client = mock(ExamWorkstationClient.class);
        var desk = new ExamDeskService(null,null,null,null,client,null,
            mock(org.springframework.transaction.PlatformTransactionManager.class));
        var bill = new Bill(1,2,3,"P");
        var one = new Part(10,"CT","PAID",null,null,null,null,null,null,null,null,false);
        var two = new Part(11,"LAB","PAID",null,null,null,null,null,null,null,null,false);
        when(client.signedAt(10,2)).thenReturn(java.util.Optional.of(Instant.EPOCH.plusSeconds(4)));
        when(client.signedAt(11,2)).thenReturn(java.util.Optional.empty());
        assertNull(desk.signed(bill,List.of(one,two)));
        when(client.signedAt(11,2)).thenReturn(java.util.Optional.of(Instant.EPOCH));
        assertEquals(Instant.EPOCH.plusSeconds(4),desk.signed(bill,List.of(one,two)));
    }

    @Test void submissionNeedsConfirmationAndIsNotRepeatable() {
        var row = new Entry(1,1,2,3,"P",null,1,null,"ASSIGNED","NOT_SUBMITTED",0);
        var done = new Part(10,"CT","DONE","DONE",null,null,null,null,"ok","31",Instant.EPOCH,true);
        var waiting = new Part(11,"LAB","DONE","DONE",null,null,null,null,"ok","32",Instant.EPOCH,false);
        assertFalse(ExamDeskService.canSubmit(row,List.of()));
        assertFalse(ExamDeskService.canSubmit(row,List.of(done,waiting)));
        assertTrue(ExamDeskService.canSubmit(row,List.of(done)));
        var sent = new Entry(1,1,2,3,"P",null,1,null,"ASSIGNED","SUBMITTED",2);
        assertFalse(ExamDeskService.canSubmit(sent,List.of(done)));
    }

    @Test void dispatchScopeCannotLeakToAnotherItemOrSurviveFailure() {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        try {
            var actor = new TriageOperator(101,20,31);
            assertThrows(BizException.class, () -> ExamDispatchScope.forItem(actor, () -> {
                assertSame(actor, ExamDispatchScope.resolve(101, () -> null));
                return ExamDispatchScope.resolve(102, () -> null);
            }));
            assertNull(ExamDispatchScope.resolve(101, () -> null));
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }
}
