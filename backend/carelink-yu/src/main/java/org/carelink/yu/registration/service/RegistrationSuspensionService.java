package org.carelink.yu.registration.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.carelink.yu.notification.service.NotificationService;
import org.carelink.yu.registration.dto.SuspensionResult;
import org.carelink.yu.registration.entity.RegistrationOrder;
import org.carelink.yu.registration.entity.RegistrationWaitlist;
import org.carelink.yu.registration.entity.ScheduleSuspension;
import org.carelink.yu.registration.enums.OccupancyOperation;
import org.carelink.yu.registration.enums.OrderStatus;
import org.carelink.yu.registration.enums.PayStatus;
import org.carelink.yu.registration.enums.WaitlistStatus;
import org.carelink.yu.registration.mapper.RegistrationOrderMapper;
import org.carelink.yu.registration.mapper.RegistrationWaitlistMapper;
import org.carelink.yu.registration.mapper.ScheduleReadMapper;
import org.carelink.yu.registration.mapper.ScheduleSuspensionMapper;
import org.carelink.yu.registration.support.AfterCommit;
import org.carelink.yu.registration.support.PaymentGateway;
import org.carelink.yu.registration.support.ScheduleGateway;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** REG-03 cancelForSuspension(scheduleId, reason, actor)：供 S039 班次停诊与 S023 整周下架联动。 */
@Service
@RequiredArgsConstructor
public class RegistrationSuspensionService {
    private final RegistrationOrderMapper orders;
    private final RegistrationWaitlistMapper waitlists;
    private final ScheduleSuspensionMapper suspensions;
    private final ScheduleReadMapper schedules;
    private final ScheduleGateway scheduleGateway;
    private final OccupancyService occupancyService;
    private final PaymentGateway paymentGateway;
    private final NotificationService notifications;

    @Transactional
    public SuspensionResult cancelForSuspension(Long scheduleId, String reason, Long actor) {
        if (scheduleId == null || actor == null) throw new BusinessException(ErrorCode.REG_INVALID);
        if (reason == null || reason.isBlank() || reason.length() > 255) {
            throw new BusinessException(ErrorCode.REG_INVALID, "停诊原因须为 1~255 字");
        }
        scheduleGateway.lockSchedule(scheduleId);
        if (schedules.findScheduleById(scheduleId) == null) {
            throw new BusinessException(ErrorCode.SCHEDULE_NOT_FOUND);
        }
        ScheduleSuspension existing = suspensions.selectOne(Wrappers.<ScheduleSuspension>lambdaQuery()
                .eq(ScheduleSuspension::getScheduleId, scheduleId));
        if (existing != null) {
            return new SuspensionResult(existing.getId(), scheduleId, existing.getAffectedOrderCount());
        }

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        String cancelReason = reason.strip();
        List<RegistrationOrder> affected = orders.selectList(Wrappers.<RegistrationOrder>lambdaQuery()
                .eq(RegistrationOrder::getScheduleId, scheduleId)
                .in(RegistrationOrder::getStatus, OrderStatus.PENDING_PAYMENT.name(),
                        OrderStatus.RESERVED.name(), OrderStatus.CHECKED_IN.name())
                .orderByAsc(RegistrationOrder::getId));
        int affectedCount = 0;
        Set<Long> notifyUsers = new LinkedHashSet<>();
        for (var order : affected) {
            if (OrderStatus.PENDING_PAYMENT.name().equals(order.getStatus())) {
                try {
                    if (order.getPayOrderNo() != null) {
                        paymentGateway.closeUnpaid(order.getPayOrderNo(), "REGISTRATION", order.getOrderNo(), actor);
                    }
                } catch (BusinessException e) {
                    throw e;
                } catch (RuntimeException e) {
                    throw new BusinessException(ErrorCode.PAYMENT_FAILED, "缴费单关闭失败");
                }
                int updated = orders.update(null, Wrappers.<RegistrationOrder>lambdaUpdate()
                        .eq(RegistrationOrder::getId, order.getId())
                        .eq(RegistrationOrder::getVersion, order.getVersion())
                        .eq(RegistrationOrder::getStatus, OrderStatus.PENDING_PAYMENT.name())
                        .set(RegistrationOrder::getStatus, OrderStatus.SUSPENDED_CANCELLED.name())
                        .set(RegistrationOrder::getCancelledAt, now)
                        .set(RegistrationOrder::getCancelReason, cancelReason)
                        .set(RegistrationOrder::getVersion, order.getVersion() + 1));
                if (updated == 1) {
                    affectedCount++;
                    occupancyService.changeOccupancy(order.getScheduleId(), order.getSlotId(),
                            OccupancyOperation.RELEASE_ORDER, order.getId());
                    notifyUsers.add(order.getUserId());
                }
            } else {
                PaymentGateway.Refunded refunded;
                try {
                    refunded = paymentGateway.refundFull(order.getPayOrderNo(), "REGISTRATION",
                            order.getOrderNo(), "SUSPENSION", cancelReason, actor);
                } catch (BusinessException e) {
                    throw e;
                } catch (RuntimeException e) {
                    throw new BusinessException(ErrorCode.PAYMENT_FAILED, "缴费单退款失败");
                }
                LocalDateTime refundedAt = refunded.refundedAt() == null ? now
                        : OrderCreationService.local(refunded.refundedAt());
                String oldStatus = order.getStatus();
                int updated = orders.update(null, Wrappers.<RegistrationOrder>lambdaUpdate()
                        .eq(RegistrationOrder::getId, order.getId())
                        .eq(RegistrationOrder::getVersion, order.getVersion())
                        .eq(RegistrationOrder::getStatus, oldStatus)
                        .set(RegistrationOrder::getStatus, OrderStatus.SUSPENDED_CANCELLED.name())
                        .set(RegistrationOrder::getPayStatus, PayStatus.REFUNDED.name())
                        .set(RegistrationOrder::getRefundNo, refunded.refundNo())
                        .set(RegistrationOrder::getRefundedAt, refundedAt)
                        .set(RegistrationOrder::getCancelledAt, now)
                        .set(RegistrationOrder::getCancelReason, cancelReason)
                        .set(RegistrationOrder::getVersion, order.getVersion() + 1));
                if (updated == 1) {
                    affectedCount++;
                    occupancyService.changeOccupancy(order.getScheduleId(), order.getSlotId(),
                            OccupancyOperation.RELEASE_ORDER, order.getId());
                    notifyUsers.add(order.getUserId());
                }
            }
        }

        // 停诊范围内候补失效并归还已有预留，禁止继续通知下一位。
        List<RegistrationWaitlist> waiting = waitlists.selectList(Wrappers.<RegistrationWaitlist>lambdaQuery()
                .eq(RegistrationWaitlist::getScheduleId, scheduleId)
                .in(RegistrationWaitlist::getStatus, WaitlistStatus.QUEUING.name(),
                        WaitlistStatus.NOTIFIED.name())
                .orderByAsc(RegistrationWaitlist::getId));
        for (var row : waiting) {
            boolean wasNotified = WaitlistStatus.NOTIFIED.name().equals(row.getStatus());
            int updated = waitlists.update(null, Wrappers.<RegistrationWaitlist>lambdaUpdate()
                    .eq(RegistrationWaitlist::getId, row.getId())
                    .eq(RegistrationWaitlist::getVersion, row.getVersion())
                    .eq(RegistrationWaitlist::getStatus, row.getStatus())
                    .set(RegistrationWaitlist::getStatus, WaitlistStatus.EXPIRED.name())
                    .set(RegistrationWaitlist::getVersion, row.getVersion() + 1));
            if (updated == 1 && wasNotified && row.getAssignedSlotId() != null) {
                occupancyService.changeOccupancy(row.getScheduleId(), row.getAssignedSlotId(),
                        OccupancyOperation.RELEASE_HOLD, row.getId());
            }
        }

        ScheduleSuspension suspension = new ScheduleSuspension();
        suspension.setScheduleId(scheduleId);
        suspension.setReason(cancelReason);
        suspension.setAffectedOrderCount(affectedCount);
        suspension.setOperatorId(actor);
        suspension.setCreateTime(now);
        suspension.setUpdateTime(now);
        try {
            suspensions.insert(suspension);
        } catch (DuplicateKeyException e) {
            ScheduleSuspension raced = suspensions.selectOne(Wrappers.<ScheduleSuspension>lambdaQuery()
                    .eq(ScheduleSuspension::getScheduleId, scheduleId));
            if (raced != null) {
                return new SuspensionResult(raced.getId(), scheduleId, raced.getAffectedOrderCount());
            }
            throw e;
        }

        Long suspensionId = suspension.getId();
        List<Long> recipients = new ArrayList<>(notifyUsers);
        if (!recipients.isEmpty()) {
            AfterCommit.run(() -> notifications.send(recipients, "SUSPENSION_NOTICE",
                    java.util.Map.of("scheduleId", scheduleId.toString()), "REGISTRATION", suspensionId));
        }
        return new SuspensionResult(suspensionId, scheduleId, affectedCount);
    }
}
