package org.carelink.yu.schedule.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import org.carelink.yu.auth.LoginUser;
import org.carelink.yu.auth.SecurityUtils;
import org.carelink.yu.schedule.dto.ReasonVersionRequest;
import org.carelink.yu.schedule.dto.SlotStatusRequest;
import org.carelink.yu.schedule.dto.SlotView;
import org.carelink.yu.schedule.dto.SuspensionView;
import org.carelink.yu.schedule.dto.WeekPlanView;
import org.carelink.yu.schedule.entity.Schedule;
import org.carelink.yu.schedule.entity.ScheduleSlot;
import org.carelink.yu.schedule.entity.WeekPlan;
import org.carelink.yu.schedule.enums.ScheduleStatus;
import org.carelink.yu.schedule.enums.SlotStatus;
import org.carelink.yu.schedule.enums.WeekPlanStatus;
import org.carelink.yu.schedule.mapper.ScheduleMapper;
import org.carelink.yu.schedule.mapper.ScheduleSlotMapper;
import org.carelink.yu.schedule.mapper.WeekPlanMapper;
import org.carelink.yu.schedule.port.ScheduleRegistrationPort;
import org.carelink.yu.schedule.support.ScheduleErrorCode;
import org.carelink.yu.schedule.support.ScheduleException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;

/**
 * 发布后运维状态流转服务：S029（单时段停约/恢复）、S039（单班停诊）、S023（整周下架）。
 * 停诊与下架统一通过 ScheduleRegistrationPort 联动预约模块 REG-03，禁止排班侧直接退款。
 */
@Service
@RequiredArgsConstructor
public class ScheduleOperationService {

    private final WeekPlanMapper weekPlanMapper;
    private final ScheduleMapper scheduleMapper;
    private final ScheduleSlotMapper scheduleSlotMapper;
    private final WeekPlanService weekPlanService;
    private final ScheduleRegistrationPort registrationPort;

    /**
     * S029：单时段 OPEN ↔ STOPPED，仅已发布且未停诊的排班允许操作。
     * 从 STOPPED 恢复为 OPEN 且尚未开始且有余量时，尝试触发 REG-04 候补通知。
     */
    @Transactional
    public SlotView updateSlotStatus(Long slotId, SlotStatusRequest request) {
        if (slotId == null || request == null || request.version() == null || request.status() == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "status 和 version 不能为空");
        }
        SlotStatus target;
        try {
            target = SlotStatus.valueOf(request.status().strip());
        } catch (IllegalArgumentException e) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "status 仅允许 OPEN 或 STOPPED");
        }
        if (target != SlotStatus.OPEN && target != SlotStatus.STOPPED) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "status 仅允许 OPEN 或 STOPPED");
        }

        ScheduleSlot slot = scheduleSlotMapper.selectByIdForUpdate(slotId);
        if (slot == null) {
            throw new ScheduleException(ScheduleErrorCode.NOT_FOUND, "预约时段不存在");
        }
        if (slot.getStatus() == SlotStatus.CANCELLED) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_PLAN_STATUS, "已取消的时段不允许修改状态");
        }
        if (!Objects.equals(slot.getVersion(), request.version())) {
            throw new ScheduleException(ScheduleErrorCode.CONFLICT, "时段版本已变更，请刷新后重试");
        }

        Schedule schedule = scheduleMapper.selectById(slot.getScheduleId());
        if (schedule == null || schedule.getStatus() != ScheduleStatus.PUBLISHED) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_PLAN_STATUS, "仅已发布且未停诊的排班时段允许停约或恢复");
        }
        WeekPlan plan = weekPlanMapper.selectById(schedule.getWeekPlanId());
        if (plan == null || plan.getStatus() != WeekPlanStatus.PUBLISHED) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_PLAN_STATUS, "所属周计划未处于已发布状态");
        }

        SlotStatus previousStatus = slot.getStatus();
        if (previousStatus != target) {
            int updated = scheduleSlotMapper.update(null, Wrappers.<ScheduleSlot>lambdaUpdate()
                    .eq(ScheduleSlot::getId, slotId)
                    .eq(ScheduleSlot::getVersion, slot.getVersion())
                    .set(ScheduleSlot::getStatus, target)
                    .set(ScheduleSlot::getVersion, slot.getVersion() + 1));
            if (updated == 0) {
                throw new ScheduleException(ScheduleErrorCode.CONFLICT, "时段并发修改冲突，请重试");
            }
            slot.setStatus(target);
            slot.setVersion(slot.getVersion() + 1);

            if (previousStatus == SlotStatus.STOPPED && target == SlotStatus.OPEN
                    && slot.remainingCount() > 0
                    && slot.getStartTime().toInstant(ZoneOffset.UTC).isAfter(Instant.now())) {
                registrationPort.offerNext(slotId);
            }
        }
        return ScheduleManageService.toSlotView(slot);
    }

    /**
     * S039：单班停诊（PUBLISHED → SUSPENDED），关闭该班全部时段并联动 REG-03 处理已有订单与候补。
     */
    @Transactional
    public SuspensionView suspendSchedule(Long scheduleId, ReasonVersionRequest request) {
        String reason = validateReasonAndVersion(request);
        if (scheduleId == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "scheduleId 不能为空");
        }
        Schedule schedule = scheduleMapper.selectById(scheduleId);
        if (schedule == null) {
            throw new ScheduleException(ScheduleErrorCode.NOT_FOUND, "排班不存在");
        }
        if (schedule.getStatus() != ScheduleStatus.PUBLISHED) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_PLAN_STATUS, "仅已发布状态的排班允许停诊");
        }
        if (!Objects.equals(schedule.getVersion(), request.version())) {
            throw new ScheduleException(ScheduleErrorCode.CONFLICT, "排班版本已变更，请刷新后重试");
        }

        // 先禁用排班与时段，阻止新占号和候补继续通知
        int updated = scheduleMapper.update(null, Wrappers.<Schedule>lambdaUpdate()
                .eq(Schedule::getId, scheduleId)
                .eq(Schedule::getStatus, ScheduleStatus.PUBLISHED)
                .eq(Schedule::getVersion, schedule.getVersion())
                .set(Schedule::getStatus, ScheduleStatus.SUSPENDED)
                .set(Schedule::getVersion, schedule.getVersion() + 1));
        if (updated == 0) {
            throw new ScheduleException(ScheduleErrorCode.CONFLICT, "排班状态已并发变更，请刷新后重试");
        }

        cancelSlotsOfSchedule(scheduleId);

        LoginUser actor = SecurityUtils.currentUser();
        ScheduleRegistrationPort.SuspensionResult result = registrationPort.cancelForSuspension(scheduleId, reason, actor);
        return new SuspensionView(result.suspensionId(), scheduleId, result.affectedOrderCount());
    }

    /**
     * S023：整周下架（PUBLISHED → CANCELLED），批量处理未结束的已发布班次并联动 REG-03。
     */
    @Transactional
    public WeekPlanView cancelWeekPlan(Long weekPlanId, ReasonVersionRequest request) {
        String reason = validateReasonAndVersion(request);
        if (weekPlanId == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "weekPlanId 不能为空");
        }
        WeekPlan plan = weekPlanMapper.selectById(weekPlanId);
        if (plan == null) {
            throw new ScheduleException(ScheduleErrorCode.NOT_FOUND, "周计划不存在");
        }
        if (plan.getStatus() != WeekPlanStatus.PUBLISHED) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_PLAN_STATUS, "仅已发布状态的周计划允许整周下架");
        }
        if (!Objects.equals(plan.getVersion(), request.version())) {
            throw new ScheduleException(ScheduleErrorCode.CONFLICT, "周计划版本已变更，请刷新后重试");
        }

        LocalDateTime nowUtc = LocalDateTime.now(ZoneOffset.UTC);
        LoginUser actor = SecurityUtils.currentUser();

        List<Schedule> schedules = scheduleMapper.selectList(Wrappers.<Schedule>lambdaQuery()
                .eq(Schedule::getWeekPlanId, weekPlanId)
                .orderByAsc(Schedule::getStartTime)
                .orderByAsc(Schedule::getId));

        for (Schedule s : schedules) {
            if (s.getStatus() != ScheduleStatus.PUBLISHED) {
                continue;
            }
            // 已结束的历史班次保持原状，不重复退款
            if (!s.getEndTime().isAfter(nowUtc)) {
                continue;
            }
            int updatedSchedule = scheduleMapper.update(null, Wrappers.<Schedule>lambdaUpdate()
                    .eq(Schedule::getId, s.getId())
                    .eq(Schedule::getStatus, ScheduleStatus.PUBLISHED)
                    .eq(Schedule::getVersion, s.getVersion())
                    .set(Schedule::getStatus, ScheduleStatus.CANCELLED)
                    .set(Schedule::getVersion, s.getVersion() + 1));
            if (updatedSchedule == 0) {
                throw new ScheduleException(ScheduleErrorCode.CONFLICT, "班次状态并发变更，请刷新后重试");
            }
            cancelSlotsOfSchedule(s.getId());
            registrationPort.cancelForSuspension(s.getId(), reason, actor);
        }

        int updatedPlan = weekPlanMapper.update(null, Wrappers.<WeekPlan>lambdaUpdate()
                .eq(WeekPlan::getId, weekPlanId)
                .eq(WeekPlan::getStatus, WeekPlanStatus.PUBLISHED)
                .eq(WeekPlan::getVersion, plan.getVersion())
                .set(WeekPlan::getStatus, WeekPlanStatus.CANCELLED)
                .set(WeekPlan::getCancelledAt, nowUtc)
                .set(WeekPlan::getCancelledBy, actor.userId())
                .set(WeekPlan::getCancelReason, reason)
                .set(WeekPlan::getVersion, plan.getVersion() + 1));
        if (updatedPlan == 0) {
            throw new ScheduleException(ScheduleErrorCode.CONFLICT, "周计划版本已变更，请刷新后重试");
        }

        return weekPlanService.getWeekPlan(weekPlanId);
    }

    private void cancelSlotsOfSchedule(Long scheduleId) {
        List<ScheduleSlot> slots = scheduleSlotMapper.selectList(Wrappers.<ScheduleSlot>lambdaQuery()
                .eq(ScheduleSlot::getScheduleId, scheduleId));
        for (ScheduleSlot slot : slots) {
            if (slot.getStatus() != SlotStatus.CANCELLED) {
                scheduleSlotMapper.update(null, Wrappers.<ScheduleSlot>lambdaUpdate()
                        .eq(ScheduleSlot::getId, slot.getId())
                        .set(ScheduleSlot::getStatus, SlotStatus.CANCELLED)
                        .set(ScheduleSlot::getVersion, (slot.getVersion() == null ? 0 : slot.getVersion()) + 1));
            }
        }
    }

    private static String validateReasonAndVersion(ReasonVersionRequest request) {
        if (request == null || request.version() == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "reason 和 version 不能为空");
        }
        String reason = request.reason() == null ? "" : request.reason().strip();
        if (reason.isEmpty() || reason.length() > 255) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "reason 长度须为 1～255");
        }
        return reason;
    }
}
