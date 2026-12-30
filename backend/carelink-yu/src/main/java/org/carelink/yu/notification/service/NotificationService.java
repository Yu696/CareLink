package org.carelink.yu.notification.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.carelink.common.PageResult;
import org.carelink.yu.auth.SecurityUtils;
import org.carelink.yu.notification.dto.*;
import org.carelink.yu.notification.entity.Notification;
import org.carelink.yu.notification.mapper.NotificationMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
@RequiredArgsConstructor
public class NotificationService {
    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);
    private static final Set<String> BIZ_TYPES = Set.of(
            "REGISTRATION", "WAITLIST", "PAYMENT", "RECORD", "INPATIENT", "PRESCRIPTION", "SYSTEM");
    private static final long REPLAY_TTL_MS = 24 * 60 * 60 * 1000L;

    private static final String REPLAY_KEY_PREFIX = "carelink:yu:idem:COM-10:";
    private static final Duration REPLAY_TTL = Duration.ofHours(24);

    private final NotificationMapper notifications;
    private final ObjectProvider<StringRedisTemplate> redisProvider;
    private final ObjectMapper json;
    private final ConcurrentHashMap<String, ReplayEntry> replay = new ConcurrentHashMap<>();

    public record ReplayEntry(String fingerprint, NotificationSendResult result, long expiresAt) {}

    private record Template(String title, String content) {}

    private static final Map<String, Template> TEMPLATES = Map.ofEntries(
            Map.entry("REGISTRATION_SUCCESS", new Template("预约成功", "您的挂号预约已成功，请按时到院就诊。")),
            Map.entry("REGISTRATION_CANCELLED", new Template("退号成功", "您的挂号已取消。")),
            Map.entry("REGISTRATION_REFUND", new Template("退款通知", "挂号费用已全额退回。")),
            Map.entry("SUSPENSION_NOTICE", new Template("停诊通知", "您预约的班次已停诊，挂号单已取消并按支付情况全额退款。")),
            Map.entry("WAITLIST_NOTIFIED", new Template("候补号源通知", "候补号源已为您预留，请在截止时间前确认。")),
            Map.entry("ADD_SLOT_RESULT", new Template("加号审核结果", "您的加号申请已有审核结果，请查看详情。")),
            Map.entry("PAYMENT", new Template("缴费通知", "您有待支付费用，请及时处理。")),
            Map.entry("PAYMENT_CREATED", new Template("缴费通知", "您有新的待支付费用，请及时处理。")),
            Map.entry("PAYMENT_SUCCESS", new Template("支付成功", "缴费已成功。")),
            Map.entry("REFUND_SUCCESS", new Template("退款成功", "费用已全额退回。"))
    );

    // ---------- BASE-09 ----------

    /** BASE-09：组内发送站内通知，按账号去重，每人一条。 */
    @Transactional
    public NotificationSendResult send(List<Long> userIds, String templateCode, Map<String, Object> params,
                                       String bizType, Long bizId) {
        if (userIds == null) throw new BusinessException(ErrorCode.COMMON_INVALID);
        LinkedHashSet<Long> distinct = new LinkedHashSet<>();
        for (Long id : userIds) if (id != null) distinct.add(id);
        if (distinct.isEmpty()) throw new BusinessException(ErrorCode.COMMON_INVALID);
        if (templateCode == null || templateCode.isBlank() || templateCode.length() > 32) {
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        }
        if (bizType == null || !BIZ_TYPES.contains(bizType)) {
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        }
        if (notifications.countEnabledUsers(distinct) != distinct.size()) {
            throw new BusinessException(ErrorCode.COMMON_UNPROCESSABLE, "接收账号不存在或已禁用");
        }
        Template template = resolveTemplate(templateCode, params);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        List<NotificationSendResult.Item> items = new ArrayList<>();
        for (Long userId : distinct) {
            Notification row = new Notification();
            row.setUserId(userId);
            row.setTitle(template.title());
            row.setContent(template.content());
            row.setMessageType(templateCode);
            row.setBizType(bizType);
            row.setBizId(bizId);
            row.setIsRead(false);
            row.setCreateTime(now);
            row.setUpdateTime(now);
            notifications.insert(row);
            items.add(new NotificationSendResult.Item(userId, row.getId(),
                    now.toInstant(ZoneOffset.UTC)));
        }
        return new NotificationSendResult(items.size(), items);
    }

    @Transactional
    public NotificationSendResult sendIdempotent(String idempotencyKey, SendNotificationRequest request) {
        validateKey(idempotencyKey);
        String fingerprint = fingerprint(request);
        idempotencyKey = org.carelink.yu.auth.ServiceIdentity.current().name() + ":" + idempotencyKey;
        StringRedisTemplate redis = redisProvider.getIfAvailable();
        if (redis != null) {
            try {
                return sendIdempotentWithRedis(redis, idempotencyKey, fingerprint, request);
            } catch (DataAccessException e) {
                log.warn("Redis unavailable for COM-10 idempotency, fallback to local: {}",
                        e.getClass().getSimpleName());
            }
        }
        return sendIdempotentLocal(idempotencyKey, fingerprint, request);
    }

    private NotificationSendResult sendIdempotentLocal(String idempotencyKey, String fingerprint,
                                                       SendNotificationRequest request) {
        long now = System.currentTimeMillis();
        replay.values().removeIf(entry -> entry.expiresAt() < now);
        String cacheKey = "COM-10:" + idempotencyKey;
        synchronized (this) {
            ReplayEntry existing = replay.get(cacheKey);
            if (existing != null && existing.expiresAt() >= now) {
                if (!existing.fingerprint().equals(fingerprint)) {
                    throw new BusinessException(ErrorCode.COMMON_CONFLICT, "相同幂等键对应不同请求内容");
                }
                return existing.result();
            }
            NotificationSendResult result = send(request.userIds(), request.templateCode(),
                    request.params(), request.bizType(), request.bizId());
            replay.put(cacheKey, new ReplayEntry(fingerprint, result, now + REPLAY_TTL_MS));
            return result;
        }
    }

    private NotificationSendResult sendIdempotentWithRedis(StringRedisTemplate redis, String key,
                                                           String fingerprint, SendNotificationRequest request) {
        String cacheKey = REPLAY_KEY_PREFIX + key;
        String claim;
        try {
            claim = json.writeValueAsString(new ReplayEntry(fingerprint, null, 0));
        } catch (JsonProcessingException e) {
            throw new BusinessException(ErrorCode.INTERNAL);
        }
        // 原子占位：SET NX EX；抢到的请求才能发送，其余请求等待或回放结果。
        Boolean acquired = redis.opsForValue().setIfAbsent(cacheKey, claim, REPLAY_TTL);
        if (!Boolean.TRUE.equals(acquired)) {
            return awaitReplay(redis, cacheKey, fingerprint);
        }
        try {
            NotificationSendResult result = send(request.userIds(), request.templateCode(),
                    request.params(), request.bizType(), request.bizId());
            ReplayEntry finalEntry = new ReplayEntry(fingerprint, result, 0);
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        writeReplay(redis, cacheKey, finalEntry);
                    }

                    @Override
                    public void afterCompletion(int status) {
                        if (status != STATUS_COMMITTED) safeDelete(redis, cacheKey);
                    }
                });
            } else {
                writeReplay(redis, cacheKey, finalEntry);
            }
            return result;
        } catch (RuntimeException e) {
            safeDelete(redis, cacheKey);
            throw e;
        }
    }

    private NotificationSendResult awaitReplay(StringRedisTemplate redis, String cacheKey, String fingerprint) {
        long deadline = System.currentTimeMillis() + 3000;
        while (true) {
            ReplayEntry existing = readReplay(redis, cacheKey);
            if (existing != null) {
                if (!existing.fingerprint().equals(fingerprint)) {
                    throw new BusinessException(ErrorCode.COMMON_CONFLICT, "相同幂等键对应不同请求内容");
                }
                if (existing.result() != null) return existing.result();
            }
            long remaining = deadline - System.currentTimeMillis();
            if (remaining <= 0) break;
            try {
                Thread.sleep(Math.min(50, remaining));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        throw new BusinessException(ErrorCode.COMMON_CONFLICT, "相同幂等键的请求正在处理中，请稍后使用同一幂等键重试");
    }

    private void safeDelete(StringRedisTemplate redis, String cacheKey) {
        try {
            redis.delete(cacheKey);
        } catch (Exception e) {
            log.warn("Failed to release COM-10 claim: {}", e.getClass().getSimpleName());
        }
    }

    private ReplayEntry readReplay(StringRedisTemplate redis, String cacheKey) {
        try {
            String raw = redis.opsForValue().get(cacheKey);
            return raw == null ? null : json.readValue(raw, ReplayEntry.class);
        } catch (Exception e) {
            log.warn("Failed to read COM-10 replay entry: {}", e.getClass().getSimpleName());
            return null;
        }
    }

    private void writeReplay(StringRedisTemplate redis, String cacheKey, ReplayEntry entry) {
        try {
            redis.opsForValue().set(cacheKey, json.writeValueAsString(entry), REPLAY_TTL);
        } catch (Exception e) {
            log.warn("Failed to store COM-10 replay entry: {}", e.getClass().getSimpleName());
            safeDelete(redis, cacheKey);
        }
    }

    // ---------- MSG-01 ~ MSG-04 ----------

    public PageResult<Notice> list(Boolean isRead, String messageType, int page, int size) {
        Long userId = SecurityUtils.userId();
        validatePaging(page, size);
        var query = Wrappers.<Notification>lambdaQuery()
                .eq(Notification::getUserId, userId)
                .eq(isRead != null, Notification::getIsRead, isRead)
                .eq(messageType != null && !messageType.isBlank(), Notification::getMessageType, messageType)
                .orderByDesc(Notification::getCreateTime)
                .orderByDesc(Notification::getId);
        Page<Notification> result = notifications.selectPage(new Page<>(page, size), query);
        List<Notice> items = result.getRecords().stream().map(this::toNotice).toList();
        return new PageResult<>(items, page, size, result.getTotal());
    }

    public UnreadCount unreadCount() {
        long count = notifications.selectCount(Wrappers.<Notification>lambdaQuery()
                .eq(Notification::getUserId, SecurityUtils.userId())
                .eq(Notification::getIsRead, false));
        return new UnreadCount(count);
    }

    @Transactional
    public ReadResult markRead(Long id) {
        Long userId = SecurityUtils.userId();
        Notification row = notifications.selectById(id);
        if (row == null || !Objects.equals(row.getUserId(), userId)) {
            throw new BusinessException(ErrorCode.COMMON_NOT_FOUND);
        }
        if (!Boolean.TRUE.equals(row.getIsRead())) {
            LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
            notifications.update(null, Wrappers.<Notification>lambdaUpdate()
                    .eq(Notification::getId, id)
                    .eq(Notification::getUserId, userId)
                    .eq(Notification::getIsRead, false)
                    .set(Notification::getIsRead, true)
                    .set(Notification::getReadTime, now));
            row = notifications.selectById(id);
        }
        return new ReadResult(id, true, instant(row.getReadTime()));
    }

    @Transactional
    public ReadAllResult readAll() {
        int updated = notifications.update(null, Wrappers.<Notification>lambdaUpdate()
                .eq(Notification::getUserId, SecurityUtils.userId())
                .eq(Notification::getIsRead, false)
                .set(Notification::getIsRead, true)
                .set(Notification::getReadTime, LocalDateTime.now(ZoneOffset.UTC)));
        return new ReadAllResult(updated);
    }

    // ---------- helpers ----------

    private Notice toNotice(Notification n) {
        String payOrderNo = null;
        if ("PAYMENT".equals(n.getBizType()) && n.getBizId() != null) {
            try {
                var ref = notifications.findPaymentRef(n.getBizId());
                if (ref != null && Objects.equals(ref.userId(), n.getUserId())) {
                    payOrderNo = ref.payOrderNo();
                }
            } catch (DataAccessException e) {
                log.warn("Payment order lookup unavailable for notification {}", n.getId());
            }
        }
        return new Notice(n.getId(), n.getTitle(), n.getContent(), n.getMessageType(),
                n.getBizType(), n.getBizId(), n.getIsRead(), instant(n.getReadTime()),
                instant(n.getCreateTime()), payOrderNo);
    }

    private static Template resolveTemplate(String templateCode, Map<String, Object> params) {
        Template known = TEMPLATES.get(templateCode);
        if (known != null) return known;
        String title = paramString(params, "title");
        String content = paramString(params, "content");
        return new Template(title == null ? templateCode : title,
                content == null ? "您有一条新的业务通知。" : content);
    }

    private static String paramString(Map<String, Object> params, String key) {
        if (params == null) return null;
        Object value = params.get(key);
        return value == null ? null : value.toString();
    }

    private static String fingerprint(SendNotificationRequest request) {
        List<Long> ids = request.userIds() == null ? List.of()
                : request.userIds().stream().filter(Objects::nonNull).sorted().toList();
        String params = request.params() == null ? "null" : new TreeMap<>(request.params()).toString();
        return ids + "|" + request.templateCode() + "|" + request.bizType() + "|"
                + request.bizId() + "|" + params;
    }

    private static void validateKey(String key) {
        if (key == null || key.isBlank() || key.length() > 64) {
            throw new BusinessException(ErrorCode.COMMON_INVALID, "缺少或非法的 Idempotency-Key");
        }
    }

    private static void validatePaging(int page, int size) {
        if (page < 1 || size < 1 || size > 100) throw new BusinessException(ErrorCode.COMMON_INVALID);
    }

    private static Instant instant(LocalDateTime time) {
        return time == null ? null : time.toInstant(ZoneOffset.UTC);
    }
}
