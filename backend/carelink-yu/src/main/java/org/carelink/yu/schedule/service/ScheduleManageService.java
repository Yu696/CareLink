package org.carelink.yu.schedule.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.PageResult;
import org.carelink.yu.auth.LoginUser;
import org.carelink.yu.auth.SecurityUtils;
import org.carelink.yu.medicalstaff.DepartmentService;
import org.carelink.yu.medicalstaff.DoctorService;
import org.carelink.yu.schedule.dto.ScheduleUpdateRequest;
import org.carelink.yu.schedule.dto.ScheduleView;
import org.carelink.yu.schedule.dto.SlotView;
import org.carelink.yu.schedule.entity.ClinicRoom;
import org.carelink.yu.schedule.entity.RegistrationLevel;
import org.carelink.yu.schedule.entity.Schedule;
import org.carelink.yu.schedule.entity.ScheduleSlot;
import org.carelink.yu.schedule.entity.ShiftPeriod;
import org.carelink.yu.schedule.entity.WeekPlan;
import org.carelink.yu.schedule.enums.EnableStatus;
import org.carelink.yu.schedule.enums.ScheduleStatus;
import org.carelink.yu.schedule.enums.SlotStatus;
import org.carelink.yu.schedule.enums.WeekPlanStatus;
import org.carelink.yu.schedule.mapper.ClinicRoomMapper;
import org.carelink.yu.schedule.mapper.ScheduleMapper;
import org.carelink.yu.schedule.mapper.ScheduleSlotMapper;
import org.carelink.yu.schedule.mapper.ShiftPeriodMapper;
import org.carelink.yu.schedule.mapper.WeekPlanMapper;
import org.carelink.yu.schedule.support.PageSupport;
import org.carelink.yu.schedule.support.ScheduleErrorCode;
import org.carelink.yu.schedule.support.ScheduleException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 排班查询、草稿维护与时段查询服务（S024～S028）。
 */
@Service
@RequiredArgsConstructor
public class ScheduleManageService {

    private static final int DEFAULT_SLOT_DURATION_MINUTES = 15;
    private static final int DEFAULT_CAPACITY_PER_SLOT = 1;

    private final ScheduleMapper scheduleMapper;
    private final ScheduleSlotMapper scheduleSlotMapper;
    private final WeekPlanMapper weekPlanMapper;
    private final ClinicRoomMapper clinicRoomMapper;
    private final ShiftPeriodMapper shiftPeriodMapper;
    private final LevelService levelService;
    private final DepartmentService departmentService;
    private final DoctorService doctorService;

    /**
     * S024：分页查询排班。ADMIN 可按任意条件查询；DOCTOR 仅能查询本人排班（按 BASE-07 映射强制过滤）。
     */
    public PageResult<ScheduleView> listSchedules(Long weekPlanId, Long doctorId, Long departmentId,
                                                  LocalDate fromDate, LocalDate toDate, ScheduleStatus status,
                                                  Integer page, Integer size) {
        int p = PageSupport.page(page);
        int s = PageSupport.size(size);
        if (fromDate != null && toDate != null && toDate.isBefore(fromDate)) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "toDate 不能早于 fromDate");
        }

        LoginUser actor = SecurityUtils.currentUser();
        Long effectiveDoctorId = doctorId;
        if (!actor.hasRole("ADMIN")) {
            Long myDoctorId = resolveMyDoctorId(actor);
            if (effectiveDoctorId != null && !Objects.equals(effectiveDoctorId, myDoctorId)) {
                return new PageResult<>(List.of(), p, s, 0);
            }
            effectiveDoctorId = myDoctorId;
        }

        var query = Wrappers.<Schedule>lambdaQuery()
                .eq(weekPlanId != null, Schedule::getWeekPlanId, weekPlanId)
                .eq(effectiveDoctorId != null, Schedule::getDoctorId, effectiveDoctorId)
                .eq(departmentId != null, Schedule::getDepartmentId, departmentId)
                .ge(fromDate != null, Schedule::getWorkDate, fromDate)
                .le(toDate != null, Schedule::getWorkDate, toDate)
                .eq(status != null, Schedule::getStatus, status)
                .orderByAsc(Schedule::getStartTime)
                .orderByAsc(Schedule::getId);

        Page<Schedule> mpPage = scheduleMapper.selectPage(new Page<>(p, s), query);
        List<ScheduleView> views = toScheduleViews(mpPage.getRecords());
        return new PageResult<>(views, p, s, mpPage.getTotal());
    }

    /**
     * S025：查询单个排班详情；DOCTOR 仅可查本人排班。
     */
    public ScheduleView getSchedule(Long scheduleId) {
        Schedule schedule = requireSchedule(scheduleId);
        enforceDoctorSelfScope(schedule);
        return toScheduleViews(List.of(schedule)).get(0);
    }

    /**
     * S026：修改草稿排班并重建时段（仅 ADMIN；校验乐观锁 version 与业务规则，同步递增周计划版本）。
     */
    @Transactional
    public ScheduleView updateDraftSchedule(Long scheduleId, ScheduleUpdateRequest request) {
        if (request == null || request.version() == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "请求体与 version 不能为空");
        }
        if (request.doctorId() == null || request.roomId() == null || request.shiftPeriodId() == null
                || request.workDate() == null || request.registrationLevelId() == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST,
                    "doctorId、roomId、shiftPeriodId、workDate、registrationLevelId 均为必填项");
        }
        int slotDuration = request.slotDurationMinutes() == null
                ? DEFAULT_SLOT_DURATION_MINUTES : request.slotDurationMinutes();
        int capacityPerSlot = request.capacityPerSlot() == null
                ? DEFAULT_CAPACITY_PER_SLOT : request.capacityPerSlot();
        if (slotDuration <= 0 || capacityPerSlot <= 0) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "slotDurationMinutes 和 capacityPerSlot 必须为正整数");
        }
        String remark = trimToNull(request.remark());
        if (remark != null && remark.length() > 500) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "remark 长度不能超过 500");
        }

        Schedule schedule = requireSchedule(scheduleId);
        if (schedule.getStatus() != ScheduleStatus.DRAFT) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_PLAN_STATUS, "仅草稿状态的排班允许修改");
        }
        if (!Objects.equals(schedule.getVersion(), request.version())) {
            throw new ScheduleException(ScheduleErrorCode.CONFLICT, "排班版本已变更，请刷新后重试");
        }

        WeekPlan plan = weekPlanMapper.selectById(schedule.getWeekPlanId());
        if (plan == null || plan.getStatus() != WeekPlanStatus.DRAFT) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_PLAN_STATUS, "仅草稿状态的周计划允许修改排班");
        }
        if (request.workDate().isBefore(plan.getStartDate()) || request.workDate().isAfter(plan.getEndDate())) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_CONFLICT, "出诊日期超出周计划起止范围");
        }

        ClinicRoom room = clinicRoomMapper.selectById(request.roomId());
        if (room == null || room.getStatus() != EnableStatus.ENABLED
                || !Objects.equals(room.getDepartmentId(), plan.getDepartmentId())) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_CONFLICT, "诊室不存在、已停用或不属于该科室");
        }

        ShiftPeriod shift = shiftPeriodMapper.selectById(request.shiftPeriodId());
        if (shift == null || shift.getStatus() != EnableStatus.ENABLED) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_CONFLICT, "班次模板不存在或已停用");
        }

        ZonedDateTime localStart = ZonedDateTime.of(request.workDate(), shift.getStartTime(), WeekPlanService.HOSPITAL_ZONE);
        LocalDate endDate = Boolean.TRUE.equals(shift.getCrossDay()) ? request.workDate().plusDays(1) : request.workDate();
        ZonedDateTime localEnd = ZonedDateTime.of(endDate, shift.getEndTime(), WeekPlanService.HOSPITAL_ZONE);
        if (!localEnd.isAfter(localStart)) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "班次结束时间必须晚于开始时间");
        }
        LocalDateTime startUtc = LocalDateTime.ofInstant(localStart.toInstant(), ZoneOffset.UTC);
        LocalDateTime endUtc = LocalDateTime.ofInstant(localEnd.toInstant(), ZoneOffset.UTC);
        long totalSeconds = Duration.between(startUtc, endUtc).getSeconds();
        if (totalSeconds <= 0 || totalSeconds % ((long) slotDuration * 60L) != 0) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "班次时长必须能被时段时长整除");
        }

        try {
            doctorService.getInDepartment(request.doctorId(), plan.getDepartmentId());
        } catch (BusinessException e) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_CONFLICT, "医生不存在或不具备该科室门诊资格");
        }

        RegistrationLevel level = levelService.requireEnabledById(request.registrationLevelId());

        // 排除自身排班后检查医生/诊室冲突
        List<Schedule> conflicts = scheduleMapper.selectList(Wrappers.<Schedule>lambdaQuery()
                .ne(Schedule::getId, scheduleId)
                .in(Schedule::getStatus, List.of(ScheduleStatus.DRAFT, ScheduleStatus.PUBLISHED))
                .lt(Schedule::getStartTime, endUtc)
                .gt(Schedule::getEndTime, startUtc)
                .and(q -> q.eq(Schedule::getDoctorId, request.doctorId()).or().eq(Schedule::getRoomId, request.roomId())));
        if (!conflicts.isEmpty()) {
            Schedule first = conflicts.get(0);
            boolean docConflict = Objects.equals(first.getDoctorId(), request.doctorId());
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_CONFLICT,
                    docConflict ? "同一医生在该时间段已存在冲突排班" : "同一诊室在该时间段已存在冲突排班",
                    Map.of("conflictScheduleId", String.valueOf(first.getId())));
        }

        int updated = scheduleMapper.update(null, Wrappers.<Schedule>lambdaUpdate()
                .eq(Schedule::getId, scheduleId)
                .eq(Schedule::getStatus, ScheduleStatus.DRAFT)
                .eq(Schedule::getVersion, schedule.getVersion())
                .set(Schedule::getDoctorId, request.doctorId())
                .set(Schedule::getRoomId, room.getId())
                .set(Schedule::getShiftPeriodId, shift.getId())
                .set(Schedule::getWorkDate, request.workDate())
                .set(Schedule::getStartTime, startUtc)
                .set(Schedule::getEndTime, endUtc)
                .set(Schedule::getSlotDurationMinutes, slotDuration)
                .set(Schedule::getCapacityPerSlot, capacityPerSlot)
                .set(Schedule::getRegistrationLevelId, level.getId())
                .set(Schedule::getRegistrationLevelName, level.getRegistrationLevelName())
                .set(Schedule::getRegistrationFee, level.getRegistrationFee())
                .set(Schedule::getRemark, remark)
                .set(Schedule::getVersion, schedule.getVersion() + 1));
        if (updated == 0) {
            throw new ScheduleException(ScheduleErrorCode.CONFLICT, "排班版本已变更，请刷新后重试");
        }

        // 重建时段
        scheduleSlotMapper.delete(Wrappers.<ScheduleSlot>lambdaQuery().eq(ScheduleSlot::getScheduleId, scheduleId));
        LocalDateTime cursor = startUtc;
        while (cursor.isBefore(endUtc)) {
            LocalDateTime next = cursor.plusMinutes(slotDuration);
            ScheduleSlot slot = new ScheduleSlot();
            slot.setScheduleId(scheduleId);
            slot.setStartTime(cursor);
            slot.setEndTime(next);
            slot.setCapacity(capacityPerSlot);
            slot.setBookedCount(0);
            slot.setHeldCount(0);
            slot.setStatus(SlotStatus.OPEN);
            slot.setVersion(0);
            scheduleSlotMapper.insert(slot);
            cursor = next;
        }

        bumpWeekPlanVersion(plan);
        return getSchedule(scheduleId);
    }

    /**
     * S027：删除草稿排班并清理对应时段，同步递增周计划版本（仅 ADMIN）。
     */
    @Transactional
    public void deleteDraftSchedule(Long scheduleId) {
        Schedule schedule = requireSchedule(scheduleId);
        if (schedule.getStatus() != ScheduleStatus.DRAFT) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_PLAN_STATUS, "仅草稿状态的排班允许删除");
        }
        WeekPlan plan = weekPlanMapper.selectById(schedule.getWeekPlanId());
        if (plan == null || plan.getStatus() != WeekPlanStatus.DRAFT) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_PLAN_STATUS, "仅草稿状态的周计划允许删除排班");
        }
        scheduleSlotMapper.delete(Wrappers.<ScheduleSlot>lambdaQuery().eq(ScheduleSlot::getScheduleId, scheduleId));
        scheduleMapper.deleteById(scheduleId);
        bumpWeekPlanVersion(plan);
    }

    /**
     * S028：查询排班下的所有时段（按开始时间升序）；DOCTOR 仅可查本人排班。
     */
    public List<SlotView> listSlots(Long scheduleId) {
        Schedule schedule = requireSchedule(scheduleId);
        enforceDoctorSelfScope(schedule);
        return scheduleSlotMapper.selectList(Wrappers.<ScheduleSlot>lambdaQuery()
                        .eq(ScheduleSlot::getScheduleId, scheduleId)
                        .orderByAsc(ScheduleSlot::getStartTime)
                        .orderByAsc(ScheduleSlot::getId))
                .stream()
                .map(ScheduleManageService::toSlotView)
                .toList();
    }

    // ---------------------------------------------------------------- helpers

    private Schedule requireSchedule(Long scheduleId) {
        if (scheduleId == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "scheduleId 不能为空");
        }
        Schedule schedule = scheduleMapper.selectById(scheduleId);
        if (schedule == null) {
            throw new ScheduleException(ScheduleErrorCode.NOT_FOUND, "排班不存在");
        }
        return schedule;
    }

    private void enforceDoctorSelfScope(Schedule schedule) {
        LoginUser actor = SecurityUtils.currentUser();
        if (actor.hasRole("ADMIN")) {
            return;
        }
        Long myDoctorId = resolveMyDoctorId(actor);
        if (!Objects.equals(schedule.getDoctorId(), myDoctorId)) {
            throw new ScheduleException(ScheduleErrorCode.FORBIDDEN, "医生仅可查看本人排班");
        }
    }

    private Long resolveMyDoctorId(LoginUser actor) {
        if (!actor.hasRole("DOCTOR")) {
            throw new ScheduleException(ScheduleErrorCode.FORBIDDEN, "无权查看排班");
        }
        try {
            return doctorService.getByUserId(actor.userId()).doctorId();
        } catch (BusinessException e) {
            throw new ScheduleException(ScheduleErrorCode.FORBIDDEN, "当前账号未关联医生档案");
        }
    }

    private void bumpWeekPlanVersion(WeekPlan plan) {
        int updated = weekPlanMapper.update(null, Wrappers.<WeekPlan>lambdaUpdate()
                .eq(WeekPlan::getId, plan.getId())
                .eq(WeekPlan::getStatus, WeekPlanStatus.DRAFT)
                .eq(WeekPlan::getVersion, plan.getVersion())
                .set(WeekPlan::getVersion, plan.getVersion() + 1));
        if (updated == 0) {
            throw new ScheduleException(ScheduleErrorCode.CONFLICT, "周计划版本已变更，请刷新后重试");
        }
    }

    private List<ScheduleView> toScheduleViews(List<Schedule> schedules) {
        if (schedules.isEmpty()) {
            return List.of();
        }
        List<Long> scheduleIds = schedules.stream().map(Schedule::getId).toList();
        Set<Long> roomIds = schedules.stream().map(Schedule::getRoomId).collect(Collectors.toSet());
        Set<Long> shiftIds = schedules.stream().map(Schedule::getShiftPeriodId).collect(Collectors.toSet());
        Set<Long> deptIds = schedules.stream().map(Schedule::getDepartmentId).collect(Collectors.toSet());
        Set<Long> doctorIds = schedules.stream().map(Schedule::getDoctorId).collect(Collectors.toSet());

        Map<Long, ClinicRoom> roomMap = clinicRoomMapper.selectBatchIds(roomIds).stream()
                .collect(Collectors.toMap(ClinicRoom::getId, Function.identity()));
        Map<Long, ShiftPeriod> shiftMap = shiftPeriodMapper.selectBatchIds(shiftIds).stream()
                .collect(Collectors.toMap(ShiftPeriod::getId, Function.identity()));

        Map<Long, String> deptNames = new HashMap<>();
        for (Long deptId : deptIds) {
            try {
                deptNames.put(deptId, departmentService.get(deptId).departmentName());
            } catch (BusinessException ignored) {
                deptNames.put(deptId, null);
            }
        }

        Map<Long, String> doctorNames = new HashMap<>();
        if (!doctorIds.isEmpty()) {
            var briefs = doctorService.search(new DoctorService.DoctorFilter(
                    new ArrayList<>(doctorIds), null, null, null, false, 1, Math.min(100, doctorIds.size())));
            for (var b : briefs.items()) {
                doctorNames.put(b.doctorId(), b.doctorName());
            }
        }

        Map<Long, int[]> slotTotals = new LinkedHashMap<>();
        List<ScheduleSlot> slots = scheduleSlotMapper.selectList(Wrappers.<ScheduleSlot>lambdaQuery()
                .in(ScheduleSlot::getScheduleId, scheduleIds));
        for (ScheduleSlot slot : slots) {
            int[] agg = slotTotals.computeIfAbsent(slot.getScheduleId(), k -> new int[3]);
            agg[0] += slot.getCapacity() == null ? 0 : slot.getCapacity();
            agg[1] += slot.getBookedCount() == null ? 0 : slot.getBookedCount();
            agg[2] += slot.getHeldCount() == null ? 0 : slot.getHeldCount();
        }

        List<ScheduleView> result = new ArrayList<>(schedules.size());
        for (Schedule s : schedules) {
            ClinicRoom room = roomMap.get(s.getRoomId());
            ShiftPeriod shift = shiftMap.get(s.getShiftPeriodId());
            int[] agg = slotTotals.getOrDefault(s.getId(), new int[3]);
            result.add(new ScheduleView(
                    s.getId(),
                    s.getWeekPlanId(),
                    s.getDepartmentId(),
                    deptNames.get(s.getDepartmentId()),
                    s.getDoctorId(),
                    doctorNames.get(s.getDoctorId()),
                    s.getRoomId(),
                    room == null ? null : room.getName(),
                    s.getShiftPeriodId(),
                    shift == null ? null : shift.getName(),
                    s.getWorkDate(),
                    s.getStartTime().toInstant(ZoneOffset.UTC),
                    s.getEndTime().toInstant(ZoneOffset.UTC),
                    s.getRegistrationLevelId(),
                    s.getRegistrationLevelName(),
                    s.getRegistrationFee(),
                    s.getSlotDurationMinutes(),
                    s.getCapacityPerSlot(),
                    s.getStatus(),
                    s.getVersion(),
                    agg[0],
                    agg[1],
                    agg[2],
                    agg[0] - agg[1] - agg[2],
                    s.getRemark()
            ));
        }
        return result;
    }

    public static SlotView toSlotView(ScheduleSlot slot) {
        int capacity = slot.getCapacity() == null ? 0 : slot.getCapacity();
        int booked = slot.getBookedCount() == null ? 0 : slot.getBookedCount();
        int held = slot.getHeldCount() == null ? 0 : slot.getHeldCount();
        return new SlotView(
                slot.getId(),
                slot.getScheduleId(),
                slot.getStartTime().toInstant(ZoneOffset.UTC),
                slot.getEndTime().toInstant(ZoneOffset.UTC),
                capacity,
                booked,
                held,
                slot.remainingCount(),
                slot.getStatus(),
                slot.getVersion()
        );
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
