package org.carelink.yu.schedule.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.PageResult;
import org.carelink.yu.auth.SecurityUtils;
import org.carelink.yu.medicalstaff.DepartmentService;
import org.carelink.yu.medicalstaff.DoctorService;
import org.carelink.yu.schedule.dto.ScheduleSaveRequest;
import org.carelink.yu.schedule.dto.ScheduleView;
import org.carelink.yu.schedule.dto.WeekPlanCreateRequest;
import org.carelink.yu.schedule.dto.WeekPlanPublishRequest;
import org.carelink.yu.schedule.dto.WeekPlanView;
import org.carelink.yu.schedule.entity.ClinicRoom;
import org.carelink.yu.schedule.entity.ImportRecord;
import org.carelink.yu.schedule.entity.RegistrationLevel;
import org.carelink.yu.schedule.entity.Schedule;
import org.carelink.yu.schedule.entity.ScheduleSlot;
import org.carelink.yu.schedule.entity.ScheduleTask;
import org.carelink.yu.schedule.entity.ShiftPeriod;
import org.carelink.yu.schedule.entity.WeekPlan;
import org.carelink.yu.schedule.enums.EnableStatus;
import org.carelink.yu.schedule.enums.ScheduleStatus;
import org.carelink.yu.schedule.enums.SlotStatus;
import org.carelink.yu.schedule.enums.WeekPlanSourceType;
import org.carelink.yu.schedule.enums.WeekPlanStatus;
import org.carelink.yu.schedule.mapper.ClinicRoomMapper;
import org.carelink.yu.schedule.mapper.ImportRecordMapper;
import org.carelink.yu.schedule.mapper.ScheduleMapper;
import org.carelink.yu.schedule.mapper.ScheduleSlotMapper;
import org.carelink.yu.schedule.mapper.ScheduleTaskMapper;
import org.carelink.yu.schedule.mapper.ShiftPeriodMapper;
import org.carelink.yu.schedule.mapper.WeekPlanMapper;
import org.carelink.yu.schedule.support.IdempotencyService;
import org.carelink.yu.schedule.support.PageSupport;
import org.carelink.yu.schedule.support.ScheduleErrorCode;
import org.carelink.yu.schedule.support.ScheduleException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.IsoFields;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 周计划与手排服务：实现 S017（创建周计划）、S020（手排并切分时段）、S022（复核并发布周计划）。
 */
@Service
@RequiredArgsConstructor
public class WeekPlanService {

    public static final ZoneId HOSPITAL_ZONE = ZoneId.of("Asia/Shanghai");
    private static final int DEFAULT_SLOT_DURATION_MINUTES = 15;
    private static final int DEFAULT_CAPACITY_PER_SLOT = 1;
    private static final Pattern ISO_WEEK_PATTERN = Pattern.compile("^(\\d{4})-W(0[1-9]|[1-4]\\d|5[0-3])$");

    private final WeekPlanMapper weekPlanMapper;
    private final ScheduleMapper scheduleMapper;
    private final ScheduleSlotMapper scheduleSlotMapper;
    private final ClinicRoomMapper clinicRoomMapper;
    private final ShiftPeriodMapper shiftPeriodMapper;
    private final ScheduleTaskMapper scheduleTaskMapper;
    private final ImportRecordMapper importRecordMapper;
    private final LevelService levelService;
    private final DepartmentService departmentService;
    private final DoctorService doctorService;
    private final IdempotencyService idempotencyService;
    private final TransactionTemplate transactionTemplate;

    private record WeekRange(String weekCode, LocalDate startDate, LocalDate endDate) {
    }

    // ---------------------------------------------------------------- S015 / S016 / S018

    /** S015：分页查询周计划列表，汇总班次数与号源容量。 */
    public PageResult<WeekPlanView> listWeekPlans(Long departmentId, String weekCode, WeekPlanStatus status,
                                                  Integer page, Integer size) {
        int p = PageSupport.page(page);
        int s = PageSupport.size(size);
        var query = Wrappers.<WeekPlan>lambdaQuery()
                .eq(departmentId != null, WeekPlan::getDepartmentId, departmentId)
                .eq(weekCode != null && !weekCode.isBlank(), WeekPlan::getWeekCode,
                        weekCode == null ? null : weekCode.strip())
                .eq(status != null, WeekPlan::getStatus, status)
                .orderByDesc(WeekPlan::getStartDate)
                .orderByDesc(WeekPlan::getId);
        Page<WeekPlan> mpPage = weekPlanMapper.selectPage(new Page<>(p, s), query);
        List<WeekPlanView> items = mpPage.getRecords().stream().map(this::buildWeekPlanView).toList();
        return new PageResult<>(items, p, s, mpPage.getTotal());
    }

    /** S016：查询单个周计划详情（含班次数与号源汇总）。 */
    public WeekPlanView getWeekPlan(Long weekPlanId) {
        return buildWeekPlanView(requireWeekPlan(weekPlanId));
    }

    /** S018：删除未发布且无智能排班任务或导入记录的草稿周计划，连同草稿排班和时段一并删除。 */
    @Transactional
    public void deleteDraftWeekPlan(Long weekPlanId) {
        WeekPlan plan = requireWeekPlan(weekPlanId);
        if (plan.getStatus() != WeekPlanStatus.DRAFT) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_PLAN_STATUS, "仅草稿状态的周计划允许删除");
        }
        long taskCount = scheduleTaskMapper.selectCount(Wrappers.<ScheduleTask>lambdaQuery()
                .eq(ScheduleTask::getWeekPlanId, weekPlanId));
        long importCount = importRecordMapper.selectCount(Wrappers.<ImportRecord>lambdaQuery()
                .eq(ImportRecord::getWeekPlanId, weekPlanId));
        if (taskCount > 0 || importCount > 0) {
            throw new ScheduleException(ScheduleErrorCode.UNPROCESSABLE, "周计划已关联排班任务或导入记录，不允许删除");
        }
        List<Schedule> schedules = scheduleMapper.selectList(Wrappers.<Schedule>lambdaQuery()
                .eq(Schedule::getWeekPlanId, weekPlanId));
        if (!schedules.isEmpty()) {
            List<Long> scheduleIds = schedules.stream().map(Schedule::getId).toList();
            scheduleSlotMapper.delete(Wrappers.<ScheduleSlot>lambdaQuery()
                    .in(ScheduleSlot::getScheduleId, scheduleIds));
            scheduleMapper.delete(Wrappers.<Schedule>lambdaQuery()
                    .eq(Schedule::getWeekPlanId, weekPlanId));
        }
        weekPlanMapper.deleteById(weekPlanId);
    }

    public WeekPlanView buildWeekPlanView(WeekPlan plan) {
        List<Schedule> schedules = scheduleMapper.selectList(Wrappers.<Schedule>lambdaQuery()
                .eq(Schedule::getWeekPlanId, plan.getId()));
        int totalCapacity = 0;
        int bookedCount = 0;
        int heldCount = 0;
        if (!schedules.isEmpty()) {
            List<Long> scheduleIds = schedules.stream().map(Schedule::getId).toList();
            List<ScheduleSlot> slots = scheduleSlotMapper.selectList(Wrappers.<ScheduleSlot>lambdaQuery()
                    .in(ScheduleSlot::getScheduleId, scheduleIds));
            for (ScheduleSlot slot : slots) {
                totalCapacity += slot.getCapacity() == null ? 0 : slot.getCapacity();
                bookedCount += slot.getBookedCount() == null ? 0 : slot.getBookedCount();
                heldCount += slot.getHeldCount() == null ? 0 : slot.getHeldCount();
            }
        }
        return new WeekPlanView(
                plan.getId(),
                plan.getDepartmentId(),
                plan.getWeekCode(),
                plan.getRevision(),
                plan.getStartDate(),
                plan.getEndDate(),
                plan.getStatus(),
                plan.getSourceType(),
                plan.getVersion(),
                schedules.size(),
                totalCapacity,
                bookedCount,
                heldCount,
                totalCapacity - bookedCount - heldCount
        );
    }

    // ---------------------------------------------------------------- S017

    /**
     * S017：创建周计划（DRAFT），按账号 + S017 + Idempotency-Key 去重。
     */
    public WeekPlanView createWeekPlan(WeekPlanCreateRequest request, String idempotencyKey) {
        if (request == null || request.departmentId() == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "departmentId 不能为空");
        }
        WeekRange range = parseIsoWeek(request.weekCode());
        WeekPlanCreateRequest normalized = new WeekPlanCreateRequest(request.departmentId(), range.weekCode());
        return idempotencyService.execute("S017", idempotencyKey, normalized, WeekPlanView.class,
                () -> transactionTemplate.execute(status -> doCreateWeekPlan(normalized.departmentId(), range)));
    }

    private WeekPlanView doCreateWeekPlan(Long departmentId, WeekRange range) {
        requireEnabledDepartment(departmentId);

        long activeCount = weekPlanMapper.selectCount(Wrappers.<WeekPlan>lambdaQuery()
                .eq(WeekPlan::getDepartmentId, departmentId)
                .eq(WeekPlan::getWeekCode, range.weekCode())
                .in(WeekPlan::getStatus, List.of(WeekPlanStatus.DRAFT, WeekPlanStatus.PUBLISHED)));
        if (activeCount > 0) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_DUPLICATE, "同科室同周已存在未下架的周计划");
        }

        int nextRevision = weekPlanMapper.selectMaxRevision(departmentId, range.weekCode()) + 1;

        WeekPlan plan = new WeekPlan();
        plan.setDepartmentId(departmentId);
        plan.setWeekCode(range.weekCode());
        plan.setStartDate(range.startDate());
        plan.setEndDate(range.endDate());
        plan.setSourceType(WeekPlanSourceType.MANUAL);
        plan.setStatus(WeekPlanStatus.DRAFT);
        plan.setCreatedBy(SecurityUtils.userId());
        plan.setVersion(0);
        plan.setRevision(nextRevision);

        try {
            weekPlanMapper.insert(plan);
        } catch (DuplicateKeyException e) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_DUPLICATE, "同科室同周计划并发创建冲突");
        }

        return new WeekPlanView(
                plan.getId(),
                plan.getDepartmentId(),
                plan.getWeekCode(),
                plan.getRevision(),
                plan.getStartDate(),
                plan.getEndDate(),
                plan.getStatus(),
                plan.getSourceType(),
                plan.getVersion(),
                0, 0, 0, 0, 0
        );
    }

    // ---------------------------------------------------------------- S020

    /**
     * S020：在 DRAFT 周计划下手工新增排班并按时段切分写入 schedule_slot，同步递增周计划版本。
     */
    @Transactional
    public ScheduleView addManualSchedule(Long weekPlanId, ScheduleSaveRequest request) {
        if (weekPlanId == null || request == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "请求参数不能为空");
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

        WeekPlan plan = requireWeekPlan(weekPlanId);
        if (plan.getStatus() != WeekPlanStatus.DRAFT) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_PLAN_STATUS, "仅草稿状态的周计划允许手工排班");
        }

        if (request.workDate().isBefore(plan.getStartDate()) || request.workDate().isAfter(plan.getEndDate())) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_CONFLICT, "出诊日期超出周计划起止范围");
        }

        DepartmentService.DepartmentView department = requireEnabledDepartment(plan.getDepartmentId());

        ClinicRoom room = clinicRoomMapper.selectById(request.roomId());
        if (room == null || room.getStatus() != EnableStatus.ENABLED
                || !Objects.equals(room.getDepartmentId(), plan.getDepartmentId())) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_CONFLICT, "诊室不存在、已停用或不属于该科室");
        }

        ShiftPeriod shift = shiftPeriodMapper.selectById(request.shiftPeriodId());
        if (shift == null || shift.getStatus() != EnableStatus.ENABLED) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_CONFLICT, "班次模板不存在或已停用");
        }

        LocalDateTime[] utcBounds = computeShiftUtcBounds(request.workDate(), shift);
        LocalDateTime startUtc = utcBounds[0];
        LocalDateTime endUtc = utcBounds[1];
        long totalSeconds = Duration.between(startUtc, endUtc).getSeconds();
        long slotSeconds = (long) slotDuration * 60L;
        if (totalSeconds <= 0 || totalSeconds % slotSeconds != 0) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "班次时长必须能被时段时长整除");
        }

        DoctorService.DoctorBrief doctor = requireDoctorOutpatientInDepartment(
                request.doctorId(), plan.getDepartmentId());

        RegistrationLevel level = levelService.requireEnabledById(request.registrationLevelId());

        checkActiveConflicts(request.doctorId(), request.roomId(), startUtc, endUtc, null,
                List.of(ScheduleStatus.DRAFT, ScheduleStatus.PUBLISHED));

        Schedule schedule = new Schedule();
        schedule.setWeekPlanId(plan.getId());
        schedule.setDoctorId(request.doctorId());
        schedule.setDepartmentId(plan.getDepartmentId());
        schedule.setRoomId(room.getId());
        schedule.setShiftPeriodId(shift.getId());
        schedule.setWorkDate(request.workDate());
        schedule.setStartTime(startUtc);
        schedule.setEndTime(endUtc);
        schedule.setSlotDurationMinutes(slotDuration);
        schedule.setCapacityPerSlot(capacityPerSlot);
        schedule.setRegistrationLevelId(level.getId());
        schedule.setRegistrationLevelName(level.getRegistrationLevelName());
        schedule.setRegistrationFee(level.getRegistrationFee());
        schedule.setStatus(ScheduleStatus.DRAFT);
        schedule.setRemark(remark);
        schedule.setCreatedBy(SecurityUtils.userId());
        schedule.setVersion(0);
        scheduleMapper.insert(schedule);

        int slotCount = 0;
        LocalDateTime cursor = startUtc;
        while (cursor.isBefore(endUtc)) {
            LocalDateTime next = cursor.plusMinutes(slotDuration);
            ScheduleSlot slot = new ScheduleSlot();
            slot.setScheduleId(schedule.getId());
            slot.setStartTime(cursor);
            slot.setEndTime(next);
            slot.setCapacity(capacityPerSlot);
            slot.setBookedCount(0);
            slot.setHeldCount(0);
            slot.setStatus(SlotStatus.OPEN);
            slot.setVersion(0);
            scheduleSlotMapper.insert(slot);
            slotCount++;
            cursor = next;
        }

        int updatedPlan = weekPlanMapper.update(null, Wrappers.<WeekPlan>lambdaUpdate()
                .eq(WeekPlan::getId, plan.getId())
                .eq(WeekPlan::getStatus, WeekPlanStatus.DRAFT)
                .eq(WeekPlan::getVersion, plan.getVersion())
                .set(WeekPlan::getVersion, plan.getVersion() + 1));
        if (updatedPlan == 0) {
            throw new ScheduleException(ScheduleErrorCode.CONFLICT, "周计划版本已变更，请刷新后重试");
        }

        int totalCapacity = slotCount * capacityPerSlot;
        return new ScheduleView(
                schedule.getId(),
                schedule.getWeekPlanId(),
                schedule.getDepartmentId(),
                department.departmentName(),
                schedule.getDoctorId(),
                doctor.doctorName(),
                schedule.getRoomId(),
                room.getName(),
                schedule.getShiftPeriodId(),
                shift.getName(),
                schedule.getWorkDate(),
                schedule.getStartTime().toInstant(ZoneOffset.UTC),
                schedule.getEndTime().toInstant(ZoneOffset.UTC),
                schedule.getRegistrationLevelId(),
                schedule.getRegistrationLevelName(),
                schedule.getRegistrationFee(),
                schedule.getSlotDurationMinutes(),
                schedule.getCapacityPerSlot(),
                schedule.getStatus(),
                schedule.getVersion(),
                totalCapacity,
                0,
                0,
                totalCapacity,
                schedule.getRemark()
        );
    }

    // ---------------------------------------------------------------- S022

    /**
     * S022：复核非空、门诊资格、跨科室医生/诊室冲突与号别标准价后整周发布。
     */
    @Transactional
    public WeekPlanView publishWeekPlan(Long weekPlanId, WeekPlanPublishRequest request) {
        if (weekPlanId == null || request == null || request.version() == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "version 不能为空");
        }

        WeekPlan plan = requireWeekPlan(weekPlanId);
        if (plan.getStatus() != WeekPlanStatus.DRAFT) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_PLAN_STATUS, "仅草稿状态的周计划允许发布");
        }
        if (!Objects.equals(plan.getVersion(), request.version())) {
            throw new ScheduleException(ScheduleErrorCode.CONFLICT, "周计划版本已变更，请刷新后重试");
        }

        requireEnabledDepartment(plan.getDepartmentId());

        long otherPublished = weekPlanMapper.selectCount(Wrappers.<WeekPlan>lambdaQuery()
                .eq(WeekPlan::getDepartmentId, plan.getDepartmentId())
                .eq(WeekPlan::getWeekCode, plan.getWeekCode())
                .eq(WeekPlan::getStatus, WeekPlanStatus.PUBLISHED)
                .ne(WeekPlan::getId, plan.getId()));
        if (otherPublished > 0) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_DUPLICATE, "同科室同周已存在已发布的周计划");
        }

        List<Schedule> schedules = scheduleMapper.selectList(Wrappers.<Schedule>lambdaQuery()
                .eq(Schedule::getWeekPlanId, plan.getId())
                .eq(Schedule::getStatus, ScheduleStatus.DRAFT)
                .orderByAsc(Schedule::getStartTime)
                .orderByAsc(Schedule::getId));
        if (schedules.isEmpty()) {
            throw new ScheduleException(ScheduleErrorCode.UNPROCESSABLE, "周计划下没有可发布的排班");
        }

        // 1. 逐条复核：日期、诊室、门诊资格、号别状态与标准价快照、时段非空
        List<Long> scheduleIds = new ArrayList<>(schedules.size());
        for (Schedule s : schedules) {
            scheduleIds.add(s.getId());
            if (s.getWorkDate().isBefore(plan.getStartDate()) || s.getWorkDate().isAfter(plan.getEndDate())) {
                throw new ScheduleException(ScheduleErrorCode.SCHEDULE_CONFLICT,
                        "排班日期超出周计划范围", Map.of("scheduleId", String.valueOf(s.getId())));
            }
            ClinicRoom room = clinicRoomMapper.selectById(s.getRoomId());
            if (room == null || room.getStatus() != EnableStatus.ENABLED
                    || !Objects.equals(room.getDepartmentId(), plan.getDepartmentId())) {
                throw new ScheduleException(ScheduleErrorCode.SCHEDULE_CONFLICT,
                        "排班诊室不存在、已停用或不属于本科室", Map.of("scheduleId", String.valueOf(s.getId())));
            }
            requireDoctorOutpatientInDepartment(s.getDoctorId(), s.getDepartmentId());

            RegistrationLevel level = levelService.requireEnabledById(s.getRegistrationLevelId());
            if (s.getRegistrationFee() == null || s.getRegistrationFee().compareTo(level.getRegistrationFee()) != 0) {
                Map<String, Object> priceDiff = new LinkedHashMap<>();
                priceDiff.put("scheduleId", String.valueOf(s.getId()));
                priceDiff.put("registrationLevelId", String.valueOf(level.getId()));
                priceDiff.put("snapshotFee", s.getRegistrationFee());
                priceDiff.put("currentFee", level.getRegistrationFee());
                throw new ScheduleException(ScheduleErrorCode.SCHEDULE_CONFLICT,
                        "号别标准挂号费已变化，请管理员重新确认后再发布", priceDiff);
            }
        }

        // 2. 计划内两两时间重叠检查（同一医生或同一诊室）
        for (int i = 0; i < schedules.size(); i++) {
            Schedule a = schedules.get(i);
            for (int j = i + 1; j < schedules.size(); j++) {
                Schedule b = schedules.get(j);
                boolean overlaps = a.getStartTime().isBefore(b.getEndTime())
                        && a.getEndTime().isAfter(b.getStartTime());
                if (!overlaps) {
                    continue;
                }
                if (Objects.equals(a.getDoctorId(), b.getDoctorId())) {
                    throw new ScheduleException(ScheduleErrorCode.SCHEDULE_CONFLICT,
                            "周计划内同一医生存在时间重叠",
                            Map.of("scheduleId", String.valueOf(a.getId()), "conflictScheduleId", String.valueOf(b.getId())));
                }
                if (Objects.equals(a.getRoomId(), b.getRoomId())) {
                    throw new ScheduleException(ScheduleErrorCode.SCHEDULE_CONFLICT,
                            "周计划内同一诊室存在时间重叠",
                            Map.of("scheduleId", String.valueOf(a.getId()), "conflictScheduleId", String.valueOf(b.getId())));
                }
            }
        }

        // 3. 跨周计划/跨科室已发布班次冲突复核
        for (Schedule s : schedules) {
            checkActiveConflicts(s.getDoctorId(), s.getRoomId(), s.getStartTime(), s.getEndTime(),
                    plan.getId(), List.of(ScheduleStatus.PUBLISHED));
        }

        // 4. 校验每个排班均有预约时段并汇总容量
        List<ScheduleSlot> allSlots = scheduleSlotMapper.selectList(Wrappers.<ScheduleSlot>lambdaQuery()
                .in(ScheduleSlot::getScheduleId, scheduleIds));
        Map<Long, List<ScheduleSlot>> slotsBySchedule = new LinkedHashMap<>();
        for (ScheduleSlot slot : allSlots) {
            slotsBySchedule.computeIfAbsent(slot.getScheduleId(), k -> new ArrayList<>()).add(slot);
        }
        int totalCapacity = 0;
        int bookedCount = 0;
        int heldCount = 0;
        for (Schedule s : schedules) {
            List<ScheduleSlot> slots = slotsBySchedule.get(s.getId());
            if (slots == null || slots.isEmpty()) {
                throw new ScheduleException(ScheduleErrorCode.UNPROCESSABLE,
                        "排班缺少可预约时段，无法发布", Map.of("scheduleId", String.valueOf(s.getId())));
            }
            for (ScheduleSlot slot : slots) {
                totalCapacity += slot.getCapacity() == null ? 0 : slot.getCapacity();
                bookedCount += slot.getBookedCount() == null ? 0 : slot.getBookedCount();
                heldCount += slot.getHeldCount() == null ? 0 : slot.getHeldCount();
            }
        }

        // 5. 原子更新周计划与排班为 PUBLISHED
        LocalDateTime nowUtc = LocalDateTime.now(ZoneOffset.UTC);
        int nextPlanVersion = plan.getVersion() + 1;
        int updatedPlan = weekPlanMapper.update(null, Wrappers.<WeekPlan>lambdaUpdate()
                .eq(WeekPlan::getId, plan.getId())
                .eq(WeekPlan::getStatus, WeekPlanStatus.DRAFT)
                .eq(WeekPlan::getVersion, plan.getVersion())
                .set(WeekPlan::getStatus, WeekPlanStatus.PUBLISHED)
                .set(WeekPlan::getPublishedAt, nowUtc)
                .set(WeekPlan::getPublishedBy, SecurityUtils.userId())
                .set(WeekPlan::getVersion, nextPlanVersion));
        if (updatedPlan == 0) {
            throw new ScheduleException(ScheduleErrorCode.CONFLICT, "周计划版本已变更，请刷新后重试");
        }

        for (Schedule s : schedules) {
            int updatedSchedule = scheduleMapper.update(null, Wrappers.<Schedule>lambdaUpdate()
                    .eq(Schedule::getId, s.getId())
                    .eq(Schedule::getStatus, ScheduleStatus.DRAFT)
                    .eq(Schedule::getVersion, s.getVersion())
                    .set(Schedule::getStatus, ScheduleStatus.PUBLISHED)
                    .set(Schedule::getVersion, s.getVersion() + 1));
            if (updatedSchedule == 0) {
                throw new ScheduleException(ScheduleErrorCode.CONFLICT, "排班草稿已并发修改，请刷新后重试");
            }
        }

        return new WeekPlanView(
                plan.getId(),
                plan.getDepartmentId(),
                plan.getWeekCode(),
                plan.getRevision(),
                plan.getStartDate(),
                plan.getEndDate(),
                WeekPlanStatus.PUBLISHED,
                plan.getSourceType(),
                nextPlanVersion,
                schedules.size(),
                totalCapacity,
                bookedCount,
                heldCount,
                totalCapacity - bookedCount - heldCount
        );
    }

    // ---------------------------------------------------------------- helpers

    private WeekPlan requireWeekPlan(Long weekPlanId) {
        WeekPlan plan = weekPlanMapper.selectById(weekPlanId);
        if (plan == null) {
            throw new ScheduleException(ScheduleErrorCode.NOT_FOUND, "周计划不存在");
        }
        return plan;
    }

    private DepartmentService.DepartmentView requireEnabledDepartment(Long departmentId) {
        try {
            DepartmentService.DepartmentView view = departmentService.get(departmentId);
            if (!DepartmentService.ENABLED.equals(view.status())) {
                throw new ScheduleException(ScheduleErrorCode.UNPROCESSABLE, "科室已停用，不能进行排班操作");
            }
            return view;
        } catch (BusinessException e) {
            throw new ScheduleException(ScheduleErrorCode.UNPROCESSABLE, "科室不存在或不可用");
        }
    }

    private DoctorService.DoctorBrief requireDoctorOutpatientInDepartment(Long doctorId, Long departmentId) {
        try {
            return doctorService.getInDepartment(doctorId, departmentId);
        } catch (BusinessException e) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_CONFLICT, "医生不存在或不具备该科室门诊资格");
        }
    }

    private void checkActiveConflicts(Long doctorId, Long roomId, LocalDateTime startUtc, LocalDateTime endUtc,
                                      Long excludeWeekPlanId, List<ScheduleStatus> statuses) {
        var query = Wrappers.<Schedule>lambdaQuery()
                .in(Schedule::getStatus, statuses)
                .ne(excludeWeekPlanId != null, Schedule::getWeekPlanId, excludeWeekPlanId)
                .lt(Schedule::getStartTime, endUtc)
                .gt(Schedule::getEndTime, startUtc)
                .and(q -> q.eq(Schedule::getDoctorId, doctorId).or().eq(Schedule::getRoomId, roomId));
        List<Schedule> conflicts = scheduleMapper.selectList(query);
        if (!conflicts.isEmpty()) {
            Schedule first = conflicts.get(0);
            boolean doctorConflict = Objects.equals(first.getDoctorId(), doctorId);
            String msg = doctorConflict ? "同一医生在该时间段已存在冲突排班" : "同一诊室在该时间段已存在冲突排班";
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("conflictType", doctorConflict ? "DOCTOR_OVERLAP" : "ROOM_OVERLAP");
            detail.put("conflictScheduleId", String.valueOf(first.getId()));
            detail.put("conflictDepartmentId", String.valueOf(first.getDepartmentId()));
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_CONFLICT, msg, detail);
        }
    }

    private static LocalDateTime[] computeShiftUtcBounds(LocalDate workDate, ShiftPeriod shift) {
        ZonedDateTime localStart = ZonedDateTime.of(workDate, shift.getStartTime(), HOSPITAL_ZONE);
        LocalDate endDate = Boolean.TRUE.equals(shift.getCrossDay()) ? workDate.plusDays(1) : workDate;
        ZonedDateTime localEnd = ZonedDateTime.of(endDate, shift.getEndTime(), HOSPITAL_ZONE);
        if (!localEnd.isAfter(localStart)) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "班次结束时间必须晚于开始时间");
        }
        return new LocalDateTime[]{
                LocalDateTime.ofInstant(localStart.toInstant(), ZoneOffset.UTC),
                LocalDateTime.ofInstant(localEnd.toInstant(), ZoneOffset.UTC)
        };
    }

    private static WeekRange parseIsoWeek(String weekCode) {
        if (weekCode == null || weekCode.isBlank()) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "weekCode 不能为空，格式须为 YYYY-Www");
        }
        String trimmed = weekCode.strip();
        Matcher matcher = ISO_WEEK_PATTERN.matcher(trimmed);
        if (!matcher.matches()) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "weekCode 格式错误，须为 ISO 周如 2026-W52");
        }
        int year = Integer.parseInt(matcher.group(1));
        int week = Integer.parseInt(matcher.group(2));
        try {
            LocalDate startDate = LocalDate.of(year, 1, 4)
                    .with(IsoFields.WEEK_OF_WEEK_BASED_YEAR, week)
                    .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            if (startDate.get(IsoFields.WEEK_BASED_YEAR) != year
                    || startDate.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR) != week) {
                throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "无效的 ISO 周：" + trimmed);
            }
            return new WeekRange(trimmed, startDate, startDate.plusDays(6));
        } catch (DateTimeException e) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "无效的 ISO 周：" + trimmed);
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
