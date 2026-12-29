package com.carelink.li.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.entity.IdempotencyRecord;
import com.carelink.li.mapper.IdempotencyRecordMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.function.Supplier;

/**
 * 写接口幂等：按 (caller, action, Idempotency-Key) 记录首次成功结果。
 * <p>相同键 + 相同请求摘要 → 返回首次结果，不再执行动作；相同键 + 不同请求摘要 → 409。
 * 首次失败（抛异常）不写记录，调用方修正后可用同一个键重试；结果未知时调用方应复用原键。</p>
 * <p>记录表 idempotency_record 的唯一键 (caller, action, idempotency_key) 兜底并发重复。</p>
 */
@Service
public class IdempotencyService {

    public static final int MAX_KEY_LENGTH = 64;

    private final IdempotencyRecordMapper recordMapper;
    private final ObjectMapper objectMapper;

    public IdempotencyService(IdempotencyRecordMapper recordMapper, ObjectMapper objectMapper) {
        this.recordMapper = recordMapper;
        this.objectMapper = objectMapper;
    }

    /**
     * 在幂等保护下执行动作。
     *
     * @param caller         调用身份（例如药师 doctorId）
     * @param action         动作标识（例如 LI-WS-05）
     * @param idempotencyKey 调用方传入的 Idempotency-Key，长度 1～64
     * @param requestPayload 决定请求内容的指纹对象（字段顺序固定）
     * @param responseType   首次结果反序列化类型
     * @param work           首次执行的真实动作
     */
    public <T> T execute(String caller, String action, String idempotencyKey, Object requestPayload,
                         Class<T> responseType, Supplier<T> work) {
        validateKey(idempotencyKey);
        String requestHash = hash(requestPayload);
        IdempotencyRecord existing = find(caller, action, idempotencyKey);
        if (existing != null) {
            return replay(existing, requestHash, responseType);
        }

        T result = work.get();
        String responseJson = write(result);
        IdempotencyRecord record = new IdempotencyRecord();
        record.setCaller(caller);
        record.setAction(action);
        record.setIdempotencyKey(idempotencyKey);
        record.setRequestHash(requestHash);
        record.setResponseBody(responseJson);
        record.setCreatedAt(Instant.now());
        try {
            recordMapper.insert(record);
        } catch (DuplicateKeyException e) {
            IdempotencyRecord concurrent = find(caller, action, idempotencyKey);
            if (concurrent != null) {
                return replay(concurrent, requestHash, responseType);
            }
            throw new BizException(ErrorCode.CONFLICT, "幂等键并发冲突，请复用相同请求重试");
        }
        return result;
    }

    /**
     * 在调用方事务内先占用幂等键，再执行动作。
     * <p>与 {@link #execute} 不同，首次调用会先插入 response_body 为空的幂等记录，再执行业务并补齐结果；
     * 这样并发相同键的第二个请求会阻塞在唯一键上，不会先执行一次业务动作。必须先插入再执行业务，
     * 因此本方法必须在同一个数据库事务中调用：业务失败时幂等占位和业务写入一起回滚，调用方可用原键重试。</p>
     * <p>重复键使用当前读（FOR UPDATE）复核，避免 REPEATABLE READ 快照看不到刚提交的记录。</p>
     */
    public <T> T executeClaimed(String caller, String action, String idempotencyKey, Object requestPayload,
                                Class<T> responseType, Supplier<T> work) {
        validateKey(idempotencyKey);
        String requestHash = hash(requestPayload);
        IdempotencyRecord existing = find(caller, action, idempotencyKey);
        if (existing != null) {
            return replay(existing, requestHash, responseType);
        }

        IdempotencyRecord claim = new IdempotencyRecord();
        claim.setCaller(caller);
        claim.setAction(action);
        claim.setIdempotencyKey(idempotencyKey);
        claim.setRequestHash(requestHash);
        claim.setCreatedAt(Instant.now());
        try {
            recordMapper.insert(claim);
        } catch (DuplicateKeyException e) {
            IdempotencyRecord concurrent = recordMapper.selectOne(Wrappers.<IdempotencyRecord>query()
                    .eq("caller", caller)
                    .eq("action", action)
                    .eq("idempotency_key", idempotencyKey)
                    .last("FOR UPDATE"));
            if (concurrent != null) {
                return replay(concurrent, requestHash, responseType);
            }
            throw new BizException(ErrorCode.CONFLICT, "幂等键并发冲突，请复用相同请求重试");
        }

        T result = work.get();
        IdempotencyRecord completed = new IdempotencyRecord();
        completed.setId(claim.getId());
        completed.setResponseBody(write(result));
        if (recordMapper.updateById(completed) != 1) {
            throw new BizException(ErrorCode.INTERNAL, "幂等结果保存失败，请重试");
        }
        return result;
    }

    /** 请求指纹：对载荷 JSON 做 SHA-256，输出 64 位小写十六进制。 */
    public String hash(Object payload) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(write(payload).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private void validateKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > MAX_KEY_LENGTH) {
            throw new BizException(ErrorCode.INVALID, "Idempotency-Key 必填且长度需为 1～64");
        }
    }

    private IdempotencyRecord find(String caller, String action, String idempotencyKey) {
        return recordMapper.selectOne(Wrappers.<IdempotencyRecord>lambdaQuery()
                .eq(IdempotencyRecord::getCaller, caller)
                .eq(IdempotencyRecord::getAction, action)
                .eq(IdempotencyRecord::getIdempotencyKey, idempotencyKey));
    }

    private <T> T replay(IdempotencyRecord record, String requestHash, Class<T> responseType) {
        if (!requestHash.equals(record.getRequestHash())) {
            throw new BizException(ErrorCode.CONFLICT, "Idempotency-Key 已被内容不同的请求使用");
        }
        String body = record.getResponseBody();
        if (body == null || body.isBlank()) {
            throw new BizException(ErrorCode.CONFLICT, "该 Idempotency-Key 的首次请求尚未完成，请稍后重试");
        }
        try {
            return objectMapper.readValue(body, responseType);
        } catch (Exception e) {
            throw new BizException(ErrorCode.INTERNAL, "幂等结果读取失败，请使用新的 Idempotency-Key 或联系服务方");
        }
    }

    private String write(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new BizException(ErrorCode.INTERNAL, "幂等结果序列化失败");
        }
    }
}
