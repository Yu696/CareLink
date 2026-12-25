package org.carelink.yu.schedule.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.yu.auth.SecurityUtils;
import org.carelink.yu.medicalstaff.DoctorService;
import org.carelink.yu.schedule.dto.GenerateRequest;
import org.carelink.yu.schedule.dto.TaskView;
import org.carelink.yu.schedule.entity.ClinicRoom;
import org.carelink.yu.schedule.entity.RegistrationLevel;
import org.carelink.yu.schedule.entity.Schedule;
import org.carelink.yu.schedule.entity.ScheduleRule;
import org.carelink.yu.schedule.entity.ScheduleSlot;
import org.carelink.yu.schedule.entity.ScheduleTask;
import org.carelink.yu.schedule.entity.ShiftPeriod;
import org.carelink.yu.schedule.entity.WeekPlan;
import org.carelink.yu.schedule.enums.EnableStatus;
import org.carelink.yu.schedule.enums.RuleParseStatus;
import org.carelink.yu.schedule.enums.ScheduleStatus;
import org.carelink.yu.schedule.enums.ScheduleTaskStatus;
import org.carelink.yu.schedule.enums.SlotStatus;
import org.carelink.yu.schedule.enums.WeekPlanSourceType;
import org.carelink.yu.schedule.enums.WeekPlanStatus;
import org.carelink.yu.schedule.mapper.ClinicRoomMapper;
import org.carelink.yu.schedule.mapper.ScheduleMapper;
import org.carelink.yu.schedule.mapper.ScheduleRuleMapper;
import org.carelink.yu.schedule.mapper.ScheduleSlotMapper;
import org.carelink.yu.schedule.mapper.ScheduleTaskMapper;
import org.carelink.yu.schedule.mapper.ShiftPeriodMapper;
import org.carelink.yu.schedule.mapper.WeekPlanMapper;
import org.carelink.yu.schedule.support.IdempotencyService;
import org.carelink.yu.schedule.support.ScheduleErrorCode;
import org.carelink.yu.schedule.support.ScheduleException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 智能排班生成引擎与任务查询服务（S021、S031）。
 */
@Service
@RequiredArgsConstructor
public class ScheduleGenerationService {

    private static final String ENGINE_VERSION = "local-solver-v1";

    private final WeekPlanMapper weekPlanMapper;
    private final ScheduleRuleMapper scheduleRuleMapper;
    private final ScheduleMapper scheduleMapper;
    private final ScheduleSlotMapper scheduleSlotMapper;
    private final ScheduleTaskMapper scheduleTaskMapper;
    private final ClinicRoomMapper clinicRoomMapper;
    private final ShiftPeriodMapper shiftPeriodMapper;
    private final LevelService levelService;
    private final DoctorService doctorService;
    private final IdempotencyService idempotencyService;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;

    private record PlannedShift(Long doctorId, Long roomId, Long shiftPeriodId, LocalDate workDate,
                                LocalDateTime startUtc, LocalDateTime endUtc) {
    }

    private record DoctorConstraint(Set<LocalDate> unavailableDates, int maxPerWeek, int maxPerDay, int maxConsecutive) {
    }

    /**
     * S021：按已解析规则生成一周排班草稿（Idempotency-Key 去重），保存成功后整体替换周计划草稿。
     */
    public TaskView generate(Long weekPlanId, GenerateRequest request, String idempotencyKey) {
        if (weekPlanId == null || request == null || request.ruleId() == null
                || request.registrationLevelId() == null || request.version() == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "ruleId、registrationLevelId、version 不能为空");
        }
        Map<String, Object> payload = Map.of(
                "weekPlanId", weekPlanId,
                "ruleId", request.ruleId(),
                "registrationLevelId", request.registrationLevelId(),
                "version", request.version()
        );
        return idempotencyService.execute("S021", idempotencyKey, payload, TaskView.class,
                () -> executeGeneration(weekPlanId, request));
    }

    /** S031：查询智能排班任务进度与结果摘要。 */
    public TaskView getTask(Long taskId) {
        if (taskId == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "taskId 不能为空");
        }
        ScheduleTask task = scheduleTaskMapper.selectById(taskId);
        if (task == null) {
            throw new ScheduleException(ScheduleErrorCode.NOT_FOUND, "排班任务不存在");
        }
        return toView(task);
    }

    private TaskView executeGeneration(Long weekPlanId, GenerateRequest request) {
        Long operatorId = SecurityUtils.userId();

        // 1. 校验前提条件并创建 RUNNING 任务
        ScheduleTask task = transactionTemplate.execute(st -> {
            WeekPlan plan = weekPlanMapper.selectById(weekPlanId);
            if (plan == null) {
                throw new ScheduleException(ScheduleErrorCode.NOT_FOUND, "周计划不存在");
            }
            if (plan.getStatus() != WeekPlanStatus.DRAFT) {
                throw new ScheduleException(ScheduleErrorCode.SCHEDULE_PLAN_STATUS, "仅草稿状态的周计划允许智能生成");
            }
            if (!Objects.equals(plan.getVersion(), request.version())) {
                throw new ScheduleException(ScheduleErrorCode.CONFLICT, "周计划版本已变更，请刷新后重试");
            }
            long running = scheduleTaskMapper.selectCount(Wrappers.<ScheduleTask>lambdaQuery()
                    .eq(ScheduleTask::getWeekPlanId, weekPlanId)
                    .in(ScheduleTask::getStatus, List.of(ScheduleTaskStatus.PENDING, ScheduleTaskStatus.RUNNING)));
            if (running > 0) {
                throw new ScheduleException(ScheduleErrorCode.CONFLICT, "该周计划已有排班生成任务在运行中");
            }

            ScheduleRule rule = scheduleRuleMapper.selectById(request.ruleId());
            if (rule == null) {
                throw new ScheduleException(ScheduleErrorCode.UNPROCESSABLE, "排班规则不存在");
            }
            if (!Objects.equals(rule.getDepartmentId(), plan.getDepartmentId())
                    || !Objects.equals(rule.getWeekCode(), plan.getWeekCode())) {
                throw new ScheduleException(ScheduleErrorCode.UNPROCESSABLE, "排班规则与目标周计划的科室或周次不匹配");
            }
            if (rule.getStatus() != EnableStatus.ENABLED
                    || rule.getParseStatus() != RuleParseStatus.SUCCESS
                    || rule.getParsedRule() == null) {
                throw new ScheduleException(ScheduleErrorCode.UNPROCESSABLE, "排班规则未启用或尚未解析成功");
            }

            RegistrationLevel level = levelService.requireEnabledById(request.registrationLevelId());

            ObjectNode inputJson = objectMapper.createObjectNode();
            inputJson.put("weekPlanId", String.valueOf(weekPlanId));
            inputJson.put("ruleId", String.valueOf(rule.getId()));
            inputJson.put("ruleVersion", rule.getVersion());
            inputJson.put("registrationLevelId", String.valueOf(level.getId()));
            inputJson.put("registrationFee", level.getRegistrationFee());

            ScheduleTask t = new ScheduleTask();
            t.setWeekPlanId(weekPlanId);
            t.setWeekPlanVersion(plan.getVersion());
            t.setRuleId(rule.getId());
            t.setRuleVersion(rule.getVersion());
            t.setEngineVersion(ENGINE_VERSION);
            t.setInputJson(inputJson);
            t.setStatus(ScheduleTaskStatus.RUNNING);
            t.setStartedAt(LocalDateTime.now(ZoneOffset.UTC));
            t.setCreatedBy(operatorId);
            scheduleTaskMapper.insert(t);
            return t;
        });

        // 2. 执行排班求解并原子替换草稿
        try {
            ObjectNode summary = transactionTemplate.execute(st -> solveAndReplaceDraft(task, request, operatorId));
            scheduleTaskMapper.update(null, Wrappers.<ScheduleTask>lambdaUpdate()
                    .eq(ScheduleTask::getId, task.getId())
                    .set(ScheduleTask::getStatus, ScheduleTaskStatus.SUCCESS)
                    .set(ScheduleTask::getResultSummary, summary == null ? null : summary.toString())
                    .set(ScheduleTask::getErrorMessage, null)
                    .set(ScheduleTask::getFinishedAt, LocalDateTime.now(ZoneOffset.UTC)));
        } catch (RuntimeException e) {
            String msg = e.getMessage() == null ? "排班生成失败" : e.getMessage();
            if (msg.length() > 1000) {
                msg = msg.substring(0, 1000);
            }
            scheduleTaskMapper.update(null, Wrappers.<ScheduleTask>lambdaUpdate()
                    .eq(ScheduleTask::getId, task.getId())
                    .set(ScheduleTask::getStatus, ScheduleTaskStatus.FAILED)
                    .set(ScheduleTask::getErrorMessage, msg)
                    .set(ScheduleTask::getFinishedAt, LocalDateTime.now(ZoneOffset.UTC)));
        }

        return toView(scheduleTaskMapper.selectById(task.getId()));
    }

    private ObjectNode solveAndReplaceDraft(ScheduleTask task, GenerateRequest request, Long operatorId) {
        WeekPlan plan = weekPlanMapper.selectById(task.getWeekPlanId());
        if (plan == null || plan.getStatus() != WeekPlanStatus.DRAFT
                || !Objects.equals(plan.getVersion(), task.getWeekPlanVersion())) {
            throw new ScheduleException(ScheduleErrorCode.CONFLICT, "周计划草稿已在任务执行期间变更，放弃覆盖");
        }

        ScheduleRule rule = scheduleRuleMapper.selectById(task.getRuleId());
        JsonNode parsed = rule.getParsedRule();
        RegistrationLevel level = levelService.requireEnabledById(request.registrationLevelId());

        JsonNode defaults = parsed.path("generationDefaults");
        int defaultMaxWeek = Math.max(1, defaults.path("maxShiftsPerWeek").asInt(5));
        int defaultMaxDay = Math.max(1, defaults.path("maxShiftsPerDay").asInt(1));
        int defaultMaxConsec = Math.max(1, defaults.path("maxConsecutiveDays").asInt(5));
        int slotDuration = Math.max(1, defaults.path("slotDurationMinutes").asInt(15));
        int capacityPerSlot = Math.max(1, defaults.path("capacityPerSlot").asInt(1));
        boolean balance = defaults.path("balance").asBoolean(true);

        Map<Long, DoctorConstraint> constraints = new HashMap<>();
        if (parsed.path("doctorConstraints").isArray()) {
            for (JsonNode c : parsed.path("doctorConstraints")) {
                Long docId = Long.valueOf(c.path("doctorId").asText());
                Set<LocalDate> unavail = new HashSet<>();
                if (c.path("unavailableDates").isArray()) {
                    for (JsonNode d : c.path("unavailableDates")) {
                        unavail.add(LocalDate.parse(d.asText()));
                    }
                }
                constraints.put(docId, new DoctorConstraint(
                        unavail,
                        c.path("maxShiftsPerWeek").asInt(defaultMaxWeek),
                        c.path("maxShiftsPerDay").asInt(defaultMaxDay),
                        c.path("maxConsecutiveDays").asInt(defaultMaxConsec)
                ));
            }
        }

        Map<Long, ShiftPeriod> shiftCache = new HashMap<>();
        Map<Long, ClinicRoom> roomCache = new HashMap<>();
        Set<Long> qualifiedDoctors = new HashSet<>();

        List<PlannedShift> planned = new ArrayList<>();
        Map<Long, Integer> docWeekCount = new HashMap<>();
        Map<String, Integer> docDayCount = new HashMap<>();
        Map<Long, Set<LocalDate>> docWorkDates = new HashMap<>();

        // 1. 先落实固定安排 fixedAssignments
        if (parsed.path("fixedAssignments").isArray()) {
            for (JsonNode f : parsed.path("fixedAssignments")) {
                LocalDate date = LocalDate.parse(f.path("date").asText());
                Long docId = Long.valueOf(f.path("doctorId").asText());
                Long shiftId = Long.valueOf(f.path("shiftPeriodId").asText());
                Long roomId = Long.valueOf(f.path("roomId").asText());
                PlannedShift ps = buildAndValidateCandidate(plan, docId, roomId, shiftId, date, slotDuration,
                        shiftCache, roomCache, qualifiedDoctors, constraints, defaultMaxWeek, defaultMaxDay,
                        defaultMaxConsec, planned, docWeekCount, docDayCount, docWorkDates);
                if (ps == null) {
                    throw new ScheduleException(ScheduleErrorCode.SCHEDULE_CONFLICT,
                            "固定安排不可满足或存在冲突：" + date + " 医生 " + docId);
                }
                acceptPlanned(ps, planned, docWeekCount, docDayCount, docWorkDates);
            }
        }

        // 2. 按 requirements 补足剩余医生人数
        if (parsed.path("requirements").isArray()) {
            for (JsonNode req : parsed.path("requirements")) {
                LocalDate date = LocalDate.parse(req.path("date").asText());
                Long shiftId = Long.valueOf(req.path("shiftPeriodId").asText());
                int requiredCount = req.path("doctorCount").asInt(1);

                List<Long> roomIds = readLongList(req.path("roomIds"));
                List<Long> eligibleDocs = readLongList(req.path("eligibleDoctorIds"));

                long alreadyAssigned = planned.stream()
                        .filter(p -> p.workDate().equals(date) && p.shiftPeriodId().equals(shiftId)
                                && roomIds.contains(p.roomId()))
                        .count();
                int needed = requiredCount - (int) alreadyAssigned;
                for (int i = 0; i < needed; i++) {
                    List<Long> sortedDocs = new ArrayList<>(eligibleDocs);
                    if (balance) {
                        sortedDocs.sort(Comparator.comparingInt(d -> docWeekCount.getOrDefault(d, 0)));
                    }
                    PlannedShift chosen = null;
                    outer:
                    for (Long docId : sortedDocs) {
                        for (Long roomId : roomIds) {
                            PlannedShift candidate = buildAndValidateCandidate(plan, docId, roomId, shiftId, date,
                                    slotDuration, shiftCache, roomCache, qualifiedDoctors, constraints,
                                    defaultMaxWeek, defaultMaxDay, defaultMaxConsec,
                                    planned, docWeekCount, docDayCount, docWorkDates);
                            if (candidate != null) {
                                chosen = candidate;
                                break outer;
                            }
                        }
                    }
                    if (chosen == null) {
                        throw new ScheduleException(ScheduleErrorCode.SCHEDULE_CONFLICT,
                                "排班需求无法满足：" + date + " 班次 " + shiftId + " 缺少可用医生或诊室");
                    }
                    acceptPlanned(chosen, planned, docWeekCount, docDayCount, docWorkDates);
                }
            }
        }

        if (planned.isEmpty()) {
            throw new ScheduleException(ScheduleErrorCode.UNPROCESSABLE, "规则未生成任何有效排班");
        }

        // 3. 整体替换该周计划的草稿排班和时段
        List<Schedule> oldSchedules = scheduleMapper.selectList(Wrappers.<Schedule>lambdaQuery()
                .eq(Schedule::getWeekPlanId, plan.getId()));
        if (!oldSchedules.isEmpty()) {
            List<Long> oldIds = oldSchedules.stream().map(Schedule::getId).toList();
            scheduleSlotMapper.delete(Wrappers.<ScheduleSlot>lambdaQuery().in(ScheduleSlot::getScheduleId, oldIds));
            scheduleMapper.delete(Wrappers.<Schedule>lambdaQuery().eq(Schedule::getWeekPlanId, plan.getId()));
        }

        int totalSlots = 0;
        for (PlannedShift ps : planned) {
            Schedule s = new Schedule();
            s.setWeekPlanId(plan.getId());
            s.setDoctorId(ps.doctorId());
            s.setDepartmentId(plan.getDepartmentId());
            s.setRoomId(ps.roomId());
            s.setShiftPeriodId(ps.shiftPeriodId());
            s.setWorkDate(ps.workDate());
            s.setStartTime(ps.startUtc());
            s.setEndTime(ps.endUtc());
            s.setSlotDurationMinutes(slotDuration);
            s.setCapacityPerSlot(capacityPerSlot);
            s.setRegistrationLevelId(level.getId());
            s.setRegistrationLevelName(level.getRegistrationLevelName());
            s.setRegistrationFee(level.getRegistrationFee());
            s.setStatus(ScheduleStatus.DRAFT);
            s.setCreatedBy(operatorId);
            s.setVersion(0);
            scheduleMapper.insert(s);

            LocalDateTime cursor = ps.startUtc();
            while (cursor.isBefore(ps.endUtc())) {
                LocalDateTime next = cursor.plusMinutes(slotDuration);
                ScheduleSlot slot = new ScheduleSlot();
                slot.setScheduleId(s.getId());
                slot.setStartTime(cursor);
                slot.setEndTime(next);
                slot.setCapacity(capacityPerSlot);
                slot.setBookedCount(0);
                slot.setHeldCount(0);
                slot.setStatus(SlotStatus.OPEN);
                slot.setVersion(0);
                scheduleSlotMapper.insert(slot);
                totalSlots++;
                cursor = next;
            }
        }

        int updatedPlan = weekPlanMapper.update(null, Wrappers.<WeekPlan>lambdaUpdate()
                .eq(WeekPlan::getId, plan.getId())
                .eq(WeekPlan::getStatus, WeekPlanStatus.DRAFT)
                .eq(WeekPlan::getVersion, plan.getVersion())
                .set(WeekPlan::getSourceType, WeekPlanSourceType.RULE)
                .set(WeekPlan::getRuleId, rule.getId())
                .set(WeekPlan::getRuleVersion, rule.getVersion())
                .set(WeekPlan::getVersion, plan.getVersion() + 1));
        if (updatedPlan == 0) {
            throw new ScheduleException(ScheduleErrorCode.CONFLICT, "周计划版本并发变更，放弃替换草稿");
        }

        ObjectNode summary = objectMapper.createObjectNode();
        summary.put("scheduleCount", planned.size());
        summary.put("slotCount", totalSlots);
        summary.put("totalCapacity", totalSlots * capacityPerSlot);
        summary.put("registrationLevelId", String.valueOf(level.getId()));
        summary.put("registrationFee", level.getRegistrationFee());
        return summary;
    }

    private PlannedShift buildAndValidateCandidate(
            WeekPlan plan, Long docId, Long roomId, Long shiftId, LocalDate date, int slotDuration,
            Map<Long, ShiftPeriod> shiftCache, Map<Long, ClinicRoom> roomCache, Set<Long> qualifiedDoctors,
            Map<Long, DoctorConstraint> constraints, int defMaxWeek, int defMaxDay, int defMaxConsec,
            List<PlannedShift> planned, Map<Long, Integer> docWeekCount,
            Map<String, Integer> docDayCount, Map<Long, Set<LocalDate>> docWorkDates) {

        if (date.isBefore(plan.getStartDate()) || date.isAfter(plan.getEndDate())) {
            return null;
        }
        ClinicRoom room = roomCache.computeIfAbsent(roomId, clinicRoomMapper::selectById);
        if (room == null || room.getStatus() != EnableStatus.ENABLED
                || !Objects.equals(room.getDepartmentId(), plan.getDepartmentId())) {
            return null;
        }
        ShiftPeriod shift = shiftCache.computeIfAbsent(shiftId, shiftPeriodMapper::selectById);
        if (shift == null || shift.getStatus() != EnableStatus.ENABLED) {
            return null;
        }
        if (!qualifiedDoctors.contains(docId)) {
            try {
                doctorService.getInDepartment(docId, plan.getDepartmentId());
                qualifiedDoctors.add(docId);
            } catch (BusinessException e) {
                return null;
            }
        }

        DoctorConstraint dc = constraints.getOrDefault(docId,
                new DoctorConstraint(Set.of(), defMaxWeek, defMaxDay, defMaxConsec));
        if (dc.unavailableDates().contains(date)) {
            return null;
        }
        if (docWeekCount.getOrDefault(docId, 0) + 1 > dc.maxPerWeek()) {
            return null;
        }
        if (docDayCount.getOrDefault(docId + "|" + date, 0) + 1 > dc.maxPerDay()) {
            return null;
        }
        if (wouldExceedConsecutiveDays(docWorkDates.getOrDefault(docId, Set.of()), date, dc.maxConsecutive())) {
            return null;
        }

        ZonedDateTime localStart = ZonedDateTime.of(date, shift.getStartTime(), WeekPlanService.HOSPITAL_ZONE);
        LocalDate endDate = Boolean.TRUE.equals(shift.getCrossDay()) ? date.plusDays(1) : date;
        ZonedDateTime localEnd = ZonedDateTime.of(endDate, shift.getEndTime(), WeekPlanService.HOSPITAL_ZONE);
        if (!localEnd.isAfter(localStart)) {
            return null;
        }
        LocalDateTime startUtc = LocalDateTime.ofInstant(localStart.toInstant(), ZoneOffset.UTC);
        LocalDateTime endUtc = LocalDateTime.ofInstant(localEnd.toInstant(), ZoneOffset.UTC);
        if (Duration.between(startUtc, endUtc).getSeconds() % ((long) slotDuration * 60L) != 0) {
            return null;
        }

        // 检查本次求解已选班次的重叠
        for (PlannedShift existing : planned) {
            boolean overlap = existing.startUtc().isBefore(endUtc) && existing.endUtc().isAfter(startUtc);
            if (overlap && (existing.doctorId().equals(docId) || existing.roomId().equals(roomId))) {
                return null;
            }
        }

        // 检查其他周计划/跨科室已发布班次的重叠
        long externalConflict = scheduleMapper.selectCount(Wrappers.<Schedule>lambdaQuery()
                .ne(Schedule::getWeekPlanId, plan.getId())
                .eq(Schedule::getStatus, ScheduleStatus.PUBLISHED)
                .lt(Schedule::getStartTime, endUtc)
                .gt(Schedule::getEndTime, startUtc)
                .and(q -> q.eq(Schedule::getDoctorId, docId).or().eq(Schedule::getRoomId, roomId)));
        if (externalConflict > 0) {
            return null;
        }

        return new PlannedShift(docId, roomId, shiftId, date, startUtc, endUtc);
    }

    private static void acceptPlanned(PlannedShift ps, List<PlannedShift> planned,
                                      Map<Long, Integer> docWeekCount,
                                      Map<String, Integer> docDayCount,
                                      Map<Long, Set<LocalDate>> docWorkDates) {
        planned.add(ps);
        docWeekCount.merge(ps.doctorId(), 1, Integer::sum);
        docDayCount.merge(ps.doctorId() + "|" + ps.workDate(), 1, Integer::sum);
        docWorkDates.computeIfAbsent(ps.doctorId(), k -> new HashSet<>()).add(ps.workDate());
    }

    public static boolean wouldExceedConsecutiveDays(Set<LocalDate> existingDates, LocalDate candidate, int maxConsecutive) {
        if (existingDates.contains(candidate)) {
            return false;
        }
        int streak = 1;
        LocalDate cursor = candidate.minusDays(1);
        while (existingDates.contains(cursor)) {
            streak++;
            cursor = cursor.minusDays(1);
        }
        cursor = candidate.plusDays(1);
        while (existingDates.contains(cursor)) {
            streak++;
            cursor = cursor.plusDays(1);
        }
        return streak > maxConsecutive;
    }

    private static List<Long> readLongList(JsonNode arrayNode) {
        List<Long> ids = new ArrayList<>();
        if (arrayNode != null && arrayNode.isArray()) {
            for (JsonNode n : arrayNode) {
                ids.add(Long.valueOf(n.asText()));
            }
        }
        return ids;
    }

    private static TaskView toView(ScheduleTask task) {
        return new TaskView(
                task.getId(),
                task.getWeekPlanId(),
                task.getStatus(),
                task.getErrorMessage(),
                task.getResultSummary()
        );
    }
}
