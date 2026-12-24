package org.carelink.yu.schedule.service;

import lombok.RequiredArgsConstructor;
import org.carelink.yu.schedule.dto.SlotContext;
import org.carelink.yu.schedule.entity.ClinicRoom;
import org.carelink.yu.schedule.entity.Schedule;
import org.carelink.yu.schedule.entity.ScheduleSlot;
import org.carelink.yu.schedule.entity.ShiftPeriod;
import org.carelink.yu.schedule.entity.WeekPlan;
import org.carelink.yu.schedule.enums.ScheduleStatus;
import org.carelink.yu.schedule.enums.SlotStatus;
import org.carelink.yu.schedule.enums.WeekPlanStatus;
import org.carelink.yu.schedule.mapper.ClinicRoomMapper;
import org.carelink.yu.schedule.mapper.ScheduleMapper;
import org.carelink.yu.schedule.mapper.ScheduleSlotMapper;
import org.carelink.yu.schedule.mapper.ShiftPeriodMapper;
import org.carelink.yu.schedule.mapper.WeekPlanMapper;
import org.carelink.yu.schedule.support.ScheduleErrorCode;
import org.carelink.yu.schedule.support.ScheduleException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Objects;

/**
 * 排班模块对组内其他模块提供的 Java 内部能力（SCH-01）。
 */
@Service
@RequiredArgsConstructor
public class ScheduleInternalService {

    private final WeekPlanMapper weekPlanMapper;
    private final ScheduleMapper scheduleMapper;
    private final ScheduleSlotMapper scheduleSlotMapper;
    private final ClinicRoomMapper clinicRoomMapper;
    private final ShiftPeriodMapper shiftPeriodMapper;

    /**
     * SCH-01：查询指定排班和时段的上下文信息；写流程传入 forUpdate=true 锁定时段行并校验归属。
     * 写操作需由调用方开启事务，本方法参与调用方的本地事务。
     */
    public SlotContext getSlotContext(Long scheduleId, Long slotId, boolean forUpdate) {
        if (scheduleId == null || slotId == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "scheduleId 和 slotId 不能为空");
        }

        ScheduleSlot slot = forUpdate
                ? scheduleSlotMapper.selectByIdForUpdate(slotId)
                : scheduleSlotMapper.selectById(slotId);
        if (slot == null) {
            throw new ScheduleException(ScheduleErrorCode.NOT_FOUND, "预约时段不存在");
        }
        if (!Objects.equals(slot.getScheduleId(), scheduleId)) {
            throw new ScheduleException(ScheduleErrorCode.UNPROCESSABLE, "预约时段不属于指定排班");
        }

        Schedule schedule = scheduleMapper.selectById(scheduleId);
        if (schedule == null) {
            throw new ScheduleException(ScheduleErrorCode.NOT_FOUND, "排班不存在");
        }
        WeekPlan plan = weekPlanMapper.selectById(schedule.getWeekPlanId());
        if (plan == null) {
            throw new ScheduleException(ScheduleErrorCode.NOT_FOUND, "所属周计划不存在");
        }

        ClinicRoom room = clinicRoomMapper.selectById(schedule.getRoomId());
        ShiftPeriod shift = shiftPeriodMapper.selectById(schedule.getShiftPeriodId());

        int capacity = slot.getCapacity() == null ? 0 : slot.getCapacity();
        int bookedCount = slot.getBookedCount() == null ? 0 : slot.getBookedCount();
        int heldCount = slot.getHeldCount() == null ? 0 : slot.getHeldCount();
        int remainingCount = slot.remainingCount();

        Instant slotStart = slot.getStartTime().toInstant(ZoneOffset.UTC);
        Instant slotEnd = slot.getEndTime().toInstant(ZoneOffset.UTC);
        boolean available = plan.getStatus() == WeekPlanStatus.PUBLISHED
                && schedule.getStatus() == ScheduleStatus.PUBLISHED
                && slot.getStatus() == SlotStatus.OPEN
                && slotStart.isAfter(Instant.now())
                && remainingCount > 0;

        return new SlotContext(
                plan.getId(),
                plan.getStatus(),
                plan.getVersion(),
                schedule.getId(),
                schedule.getStatus(),
                schedule.getVersion(),
                slot.getId(),
                slot.getStatus(),
                slot.getVersion(),
                schedule.getDepartmentId(),
                schedule.getDoctorId(),
                schedule.getRoomId(),
                room == null ? null : room.getName(),
                schedule.getShiftPeriodId(),
                shift == null ? null : shift.getName(),
                schedule.getWorkDate(),
                schedule.getStartTime().toInstant(ZoneOffset.UTC),
                schedule.getEndTime().toInstant(ZoneOffset.UTC),
                slotStart,
                slotEnd,
                schedule.getRegistrationLevelId(),
                schedule.getRegistrationLevelName(),
                schedule.getRegistrationFee(),
                capacity,
                bookedCount,
                heldCount,
                remainingCount,
                available
        );
    }
}
