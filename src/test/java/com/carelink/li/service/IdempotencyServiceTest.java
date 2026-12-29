package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.entity.IdempotencyRecord;
import com.carelink.li.mapper.IdempotencyRecordMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class IdempotencyServiceTest {

    public record SampleResult(String name, int count, Instant at) {
    }

    public record SampleRequest(String value) {
    }

    @Mock
    private IdempotencyRecordMapper recordMapper;

    private ObjectMapper objectMapper;
    private IdempotencyService service;

    @BeforeEach
    void setUp() {
        objectMapper = JsonMapper.builder()
                .addModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .build();
        service = new IdempotencyService(recordMapper, objectMapper);
    }

    @Test
    void firstCallRunsActionAndStoresResponseAndHash() {
        AtomicInteger calls = new AtomicInteger();
        SampleResult expected = new SampleResult("首次", 1, Instant.parse("2026-12-21T08:30:00Z"));

        SampleResult result = service.execute("caller-A", "LI-WS-99", "key-1", new SampleRequest("body"),
                SampleResult.class, () -> {
                    calls.incrementAndGet();
                    return expected;
                });

        assertThat(result).isEqualTo(expected);
        assertThat(calls.get()).isEqualTo(1);

        ArgumentCaptor<IdempotencyRecord> captor = ArgumentCaptor.forClass(IdempotencyRecord.class);
        verify(recordMapper).insert(captor.capture());
        IdempotencyRecord record = captor.getValue();
        assertThat(record.getCaller()).isEqualTo("caller-A");
        assertThat(record.getAction()).isEqualTo("LI-WS-99");
        assertThat(record.getIdempotencyKey()).isEqualTo("key-1");
        assertThat(record.getRequestHash()).isEqualTo(service.hash(new SampleRequest("body")));
        assertThat(record.getRequestHash()).hasSize(64).matches("[0-9a-f]{64}");
        assertThat(record.getResponseBody()).contains("首次").contains("2026-12-21T08:30:00Z");
        assertThat(record.getCreatedAt()).isNotNull();
    }

    @Test
    void replayWithSameKeyAndSameBodyReturnsStoredResultWithoutRunningAction() {
        SampleResult expected = new SampleResult("首次", 1, Instant.parse("2026-12-21T08:30:00Z"));
        IdempotencyRecord stored = stored("caller-A", "LI-WS-99", "key-1",
                service.hash(new SampleRequest("body")), expected);
        when(recordMapper.selectOne(any())).thenReturn(stored);
        AtomicInteger calls = new AtomicInteger();

        SampleResult replay = service.execute("caller-A", "LI-WS-99", "key-1", new SampleRequest("body"),
                SampleResult.class, () -> {
                    calls.incrementAndGet();
                    return new SampleResult("不该执行", 99, Instant.now());
                });

        assertThat(replay).isEqualTo(expected);
        assertThat(calls.get()).isZero();
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    @Test
    void sameKeyWithDifferentBodyIsConflictAndDoesNotRunAction() throws Exception {
        IdempotencyRecord stored = stored("caller-A", "LI-WS-99", "key-1",
                service.hash(new SampleRequest("original")), new SampleResult("首次", 1, Instant.now()));
        when(recordMapper.selectOne(any())).thenReturn(stored);

        assertBiz(() -> service.execute("caller-A", "LI-WS-99", "key-1", new SampleRequest("changed"),
                SampleResult.class, () -> new SampleResult("不该执行", 99, Instant.now())), ErrorCode.CONFLICT);
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    @Test
    void invalidKeysAreRejectedBeforeAnyDatabaseAccess() {
        for (String bad : new String[]{null, "", "   ", "k".repeat(65)}) {
            assertBiz(() -> service.execute("caller-A", "LI-WS-99", bad, new SampleRequest("body"),
                    SampleResult.class, () -> new SampleResult("x", 1, Instant.now())), ErrorCode.INVALID);
        }
        assertThat(service.execute("caller-A", "LI-WS-99", "k".repeat(64), new SampleRequest("body"),
                SampleResult.class, () -> new SampleResult("x", 1, Instant.now())).name()).isEqualTo("x");
        verify(recordMapper, times(1)).insert(any(IdempotencyRecord.class));
    }

    @Test
    void failedActionIsNotRecordedSoCallerCanRetryWithSameKey() {
        AtomicInteger attempts = new AtomicInteger();
        assertBiz(() -> service.execute("caller-A", "LI-WS-99", "key-1", new SampleRequest("body"),
                SampleResult.class, () -> {
                    attempts.incrementAndGet();
                    throw new BizException(ErrorCode.UNPROCESSABLE, "首次失败");
                }), ErrorCode.UNPROCESSABLE);

        SampleResult second = service.execute("caller-A", "LI-WS-99", "key-1", new SampleRequest("body"),
                SampleResult.class, () -> {
                    attempts.incrementAndGet();
                    return new SampleResult("第二次成功", 2, Instant.parse("2026-12-21T08:31:00Z"));
                });

        assertThat(attempts.get()).isEqualTo(2);
        assertThat(second.name()).isEqualTo("第二次成功");
        verify(recordMapper, times(1)).insert(any(IdempotencyRecord.class));
    }

    @Test
    void concurrentDuplicateInsertFallsBackToReplayOfCommittedRecord() {
        SampleResult expected = new SampleResult("首次", 1, Instant.parse("2026-12-21T08:30:00Z"));
        IdempotencyRecord stored = stored("caller-A", "LI-WS-99", "key-1",
                service.hash(new SampleRequest("body")), expected);
        when(recordMapper.selectOne(any())).thenReturn(null, stored);
        when(recordMapper.insert(any(IdempotencyRecord.class))).thenThrow(new DuplicateKeyException("duplicate"));

        SampleResult result = service.execute("caller-A", "LI-WS-99", "key-1", new SampleRequest("body"),
                SampleResult.class, () -> expected);

        assertThat(result).isEqualTo(expected);
        verify(recordMapper, times(2)).selectOne(any());
        verify(recordMapper, times(1)).insert(any(IdempotencyRecord.class));
    }

    @Test
    void claimedFirstCallInsertsPendingRecordBeforeWorkAndThenCompletesIt() {
        SampleResult expected = new SampleResult("首次", 1, Instant.parse("2026-12-21T08:30:00Z"));
        AtomicInteger calls = new AtomicInteger();
        when(recordMapper.insert(any(IdempotencyRecord.class))).thenAnswer(invocation -> {
            IdempotencyRecord claim = invocation.getArgument(0);
            assertThat(claim.getResponseBody()).isNull();
            claim.setId(700L);
            return 1;
        });
        when(recordMapper.updateById(any(IdempotencyRecord.class))).thenReturn(1);

        SampleResult result = service.executeClaimed("caller-A", "LI-WS-99", "key-1",
                new SampleRequest("body"), SampleResult.class, () -> {
                    calls.incrementAndGet();
                    return expected;
                });

        assertThat(result).isEqualTo(expected);
        assertThat(calls.get()).isEqualTo(1);
        ArgumentCaptor<IdempotencyRecord> inserted = ArgumentCaptor.forClass(IdempotencyRecord.class);
        verify(recordMapper).insert(inserted.capture());
        assertThat(inserted.getValue().getResponseBody()).isNull();
        ArgumentCaptor<IdempotencyRecord> completed = ArgumentCaptor.forClass(IdempotencyRecord.class);
        verify(recordMapper).updateById(completed.capture());
        assertThat(completed.getValue().getId()).isEqualTo(700L);
        assertThat(completed.getValue().getResponseBody()).contains("首次").contains("2026-12-21T08:30:00Z");
    }

    @Test
    void claimedReplayDoesNotInsertOrRunWork() {
        SampleResult expected = new SampleResult("首次", 1, Instant.parse("2026-12-21T08:30:00Z"));
        IdempotencyRecord stored = stored("caller-A", "LI-WS-99", "key-1",
                service.hash(new SampleRequest("body")), expected);
        when(recordMapper.selectOne(any())).thenReturn(stored);
        AtomicInteger calls = new AtomicInteger();

        SampleResult replay = service.executeClaimed("caller-A", "LI-WS-99", "key-1",
                new SampleRequest("body"), SampleResult.class, () -> {
                    calls.incrementAndGet();
                    return new SampleResult("不该执行", 99, Instant.now());
                });

        assertThat(replay).isEqualTo(expected);
        assertThat(calls.get()).isZero();
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
        verify(recordMapper, never()).updateById(any(IdempotencyRecord.class));
    }

    @Test
    void claimedConcurrentDuplicateReplaysWithoutRunningWork() {
        SampleResult expected = new SampleResult("首次", 1, Instant.parse("2026-12-21T08:30:00Z"));
        IdempotencyRecord stored = stored("caller-A", "LI-WS-99", "key-1",
                service.hash(new SampleRequest("body")), expected);
        when(recordMapper.selectOne(any())).thenReturn(null, stored);
        when(recordMapper.insert(any(IdempotencyRecord.class)))
                .thenThrow(new DuplicateKeyException("duplicate"));
        AtomicInteger calls = new AtomicInteger();

        SampleResult result = service.executeClaimed("caller-A", "LI-WS-99", "key-1",
                new SampleRequest("body"), SampleResult.class, () -> {
                    calls.incrementAndGet();
                    return new SampleResult("不该执行", 99, Instant.now());
                });

        assertThat(result).isEqualTo(expected);
        assertThat(calls.get()).isZero();
        verify(recordMapper, times(2)).selectOne(any());
        verify(recordMapper, times(1)).insert(any(IdempotencyRecord.class));
        verify(recordMapper, never()).updateById(any(IdempotencyRecord.class));
    }

    @Test
    void claimedWorkFailureDoesNotCompleteClaim() {
        when(recordMapper.insert(any(IdempotencyRecord.class))).thenAnswer(invocation -> {
            IdempotencyRecord claim = invocation.getArgument(0);
            claim.setId(701L);
            return 1;
        });

        assertBiz(() -> service.executeClaimed("caller-A", "LI-WS-99", "key-1",
                new SampleRequest("body"), SampleResult.class, () -> {
                    throw new BizException(ErrorCode.UNPROCESSABLE, "首次失败");
                }), ErrorCode.UNPROCESSABLE);

        verify(recordMapper, never()).updateById(any(IdempotencyRecord.class));
    }

    @Test
    void differentCallersOrActionsHashIndependently() {
        assertThat(service.hash(new SampleRequest("body"))).isNotEqualTo(service.hash(new SampleRequest("other")));
        assertThat(service.hash(new SampleRequest("body"))).isEqualTo(service.hash(new SampleRequest("body")));
        verifyNoInteractions(recordMapper);
    }

    private IdempotencyRecord stored(String caller, String action, String key, String hash, Object body) {
        try {
            IdempotencyRecord record = new IdempotencyRecord();
            record.setId(1L);
            record.setCaller(caller);
            record.setAction(action);
            record.setIdempotencyKey(key);
            record.setRequestHash(hash);
            record.setResponseBody(objectMapper.writeValueAsString(body));
            record.setCreatedAt(Instant.parse("2026-12-21T08:30:00Z"));
            return record;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void assertBiz(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call).isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException biz = (BizException) e;
                    assertThat(biz.errorCode()).isEqualTo(expected);
                });
    }
}
