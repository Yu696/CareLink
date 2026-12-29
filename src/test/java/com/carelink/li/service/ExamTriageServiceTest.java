package com.carelink.li.service;

import com.carelink.li.common.*;
import com.carelink.li.dto.ExamLine.Enqueue;
import com.carelink.li.mapper.*;
import com.carelink.li.mapper.ExamTriageMapper.*;
import com.carelink.li.port.ExamWorkstationClient;
import com.carelink.li.service.ExamTriageService.Batch;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExamTriageServiceTest {
    final ExamTriageMapper mapper = mock(ExamTriageMapper.class);
    final ExamQueueService queue = mock(ExamQueueService.class);
    final ExamStationService station = mock(ExamStationService.class);
    final ExamWorkstationClient client = mock(ExamWorkstationClient.class);
    final IdempotencyService keys = new IdempotencyService(mock(IdempotencyRecordMapper.class), new ObjectMapper());
    final ExamTriageService service = new ExamTriageService(mapper,queue,station,client,keys,mock(ExamTriageAuth.class),mock(ExamLineMapper.class));
    final OrderKey order = new OrderKey(88,11,1);
    final Batch batch = new Batch("88","11","1",List.of("101","102"));

    ExamTriageServiceTest() {
        var staff = new ExamLineMapper.Staff(31,20);
        when(queue.viewer("a")).thenReturn(staff);
        when(queue.operator("a","k")).thenReturn(staff);
    }

    Row row(long id, String state) {
        return new Row(id,"CT",state,null,null,null,null,null);
    }

    @Test
    void showsOnlyVerifiedItemsAsReadyAndDistinguishesOutages() {
        when(mapper.orders(20L,88L,true,0)).thenReturn(List.of(order));
        when(mapper.items(20L,order)).thenReturn(List.of(row(101,"PAID"),row(102,"PAID"),
                row(103,"PAID"),row(104,"DONE")));
        when(client.signedAt(101,11)).thenReturn(Optional.of(Instant.EPOCH));
        when(client.signedAt(102,11)).thenReturn(Optional.empty());
        when(client.signedAt(103,11)).thenThrow(new BizException(ErrorCode.UNAVAILABLE));
        var result = service.list("a","88",true,1).orders().getFirst();
        assertEquals(1,result.completed());
        assertEquals(List.of("READY","UNSIGNED","UNKNOWN","DONE"),
                result.items().stream().map(ExamTriageService.Item::state).toList());
        verifyNoInteractions(station);
    }

    @Test
    void neverDispatchesMixedOrdersOrDuplicateItems() {
        when(mapper.items(20L,order)).thenReturn(List.of(row(101,"PAID")));
        assertEquals(403,assertThrows(BizException.class,()->service.dispatch("a","k",batch)).code());
        assertThrows(BizException.class,()->service.dispatch("a","k",
                new Batch("88","11","1",List.of("101","101"))));
        verifyNoInteractions(station);
    }

    @Test
    void failuresArePerItemAndRetriesUseStableDistinctKeys() {
        when(mapper.items(20L,order)).thenReturn(List.of(row(101,"PAID"),row(102,"PAID")));
        when(station.arrival(eq("a"),anyString(),eq(new Enqueue("11","101"))))
                .thenThrow(new BizException(ErrorCode.CONFLICT));
        when(station.arrival(eq("a"),anyString(),eq(new Enqueue("11","102"))))
                .thenReturn(new ExamStationService.Outcome("102","1","ASSIGNED",null,"11"));
        var result = service.dispatch("a","k",batch);
        assertEquals("FAILED",result.getFirst().status());
        assertEquals("ASSIGNED",result.getLast().status());
        assertEquals(result,service.dispatch("a","k",batch));
        var captor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(station,times(4)).arrival(eq("a"),captor.capture(),any());
        var ids = captor.getAllValues();
        assertNotEquals(ids.get(0),ids.get(1));
        assertEquals(ids.subList(0,2),ids.subList(2,4));
    }

    @Test
    void stopsAfterCancellationRequest() {
        when(mapper.items(20L,order)).thenReturn(List.of(row(101,"CHECKED_IN"),row(102,"PAID")));
        when(station.arrival(eq("a"),anyString(),any()))
                .thenReturn(new ExamStationService.Outcome("101","1","REQUEST_CANCEL","ALL_OFF_DUTY",null));
        assertEquals("SKIPPED",service.dispatch("a","k",batch).getLast().status());
        verify(station).arrival(eq("a"),anyString(),any());
    }
}
