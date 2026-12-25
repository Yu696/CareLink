package org.carelink.yu.registration.service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.carelink.yu.registration.dto.SlotState;
import org.carelink.yu.registration.enums.OccupancyOperation;
import org.carelink.yu.registration.mapper.ScheduleOccupancyMapper;
import org.carelink.yu.registration.mapper.ScheduleReadMapper;
import org.carelink.yu.registration.mapper.ScheduleSlotRow;
import org.carelink.yu.registration.support.ScheduleGateway;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * REG-02 changeOccupancy(scheduleId, slotId, operation, bizId)。
 * 条件更新校验版本、原业务状态和数量边界，影响行数为零不重复扣减。
 */
@Service
@RequiredArgsConstructor
public class OccupancyService {
    private final ScheduleOccupancyMapper occupancy;
    private final ScheduleReadMapper schedules;
    private final ScheduleGateway scheduleGateway;

    @Transactional
    public SlotState changeOccupancy(long scheduleId, long slotId, OccupancyOperation operation, Long bizId) {
        var ctx = scheduleGateway.getSlotContext(scheduleId, slotId);
        if (ctx == null) throw new BusinessException(ErrorCode.SCHEDULE_NOT_FOUND);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        boolean published = "PUBLISHED".equals(ctx.getPlanStatus()) && "PUBLISHED".equals(ctx.getScheduleStatus());
        boolean notStarted = ctx.getStartTime().isAfter(now);
        int rows;
        switch (operation) {
            case BOOK -> {
                require(operation, published, notStarted, "OPEN".equals(ctx.getSlotStatus()));
                rows = occupancy.book(scheduleId, slotId, now);
                if (rows == 0) throw new BusinessException(ErrorCode.NO_QUOTA);
            }
            case HOLD -> {
                require(operation, published, notStarted, "OPEN".equals(ctx.getSlotStatus()));
                rows = occupancy.hold(scheduleId, slotId, now);
                if (rows == 0) throw new BusinessException(ErrorCode.NO_QUOTA);
            }
            case ACCEPT -> {
                if (!"PUBLISHED".equals(ctx.getScheduleStatus()) || !notStarted
                        || !("OPEN".equals(ctx.getSlotStatus()) || "STOPPED".equals(ctx.getSlotStatus()))) {
                    throw new BusinessException(ErrorCode.WAITLIST_STATE_CONFLICT, "预留号源已失效");
                }
                rows = occupancy.accept(scheduleId, slotId, now);
                if (rows == 0) throw new BusinessException(ErrorCode.WAITLIST_STATE_CONFLICT, "预留号源已失效");
            }
            case ADD -> {
                require(operation, published, notStarted, "OPEN".equals(ctx.getSlotStatus()));
                rows = occupancy.add(scheduleId, slotId, now);
                if (rows == 0) throw new BusinessException(ErrorCode.NO_QUOTA);
            }
            case RELEASE_HOLD -> rows = occupancy.releaseHold(scheduleId, slotId);
            case RELEASE_ORDER -> rows = occupancy.releaseOrder(scheduleId, slotId);
            default -> throw new IllegalStateException("Unsupported operation: " + operation);
        }
        return toState(schedules.findSlot(scheduleId, slotId));
    }

    private static void require(OccupancyOperation operation, boolean published, boolean notStarted, boolean open) {
        if (!published || !notStarted || !open) {
            throw new BusinessException(ErrorCode.SCHEDULE_NOT_BOOKABLE,
                    operation == OccupancyOperation.BOOK || operation == OccupancyOperation.HOLD
                            ? "该时段不可预约" : "该时段不可加号");
        }
    }

    private static SlotState toState(ScheduleSlotRow s) {
        return new SlotState(s.getSlotId(), s.getScheduleId(), instant(s.getStartTime()), instant(s.getEndTime()),
                s.getCapacity(), s.getBookedCount(), s.getHeldCount(),
                Math.max(0, s.getCapacity() - s.getBookedCount() - s.getHeldCount()),
                s.getStatus(), s.getVersion());
    }

    private static Instant instant(LocalDateTime time) {
        return time == null ? null : time.toInstant(ZoneOffset.UTC);
    }
}
