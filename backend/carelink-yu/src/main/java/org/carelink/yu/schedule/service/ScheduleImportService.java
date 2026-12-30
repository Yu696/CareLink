package org.carelink.yu.schedule.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.yu.auth.LoginUser;
import org.carelink.yu.auth.SecurityUtils;
import org.carelink.yu.medicalstaff.Doctor;
import org.carelink.yu.medicalstaff.DoctorMapper;
import org.carelink.yu.medicalstaff.DoctorService;
import org.carelink.yu.schedule.dto.ImportView;
import org.carelink.yu.schedule.dto.WeekPlanView;
import org.carelink.yu.schedule.entity.ClinicRoom;
import org.carelink.yu.schedule.entity.ImportRecord;
import org.carelink.yu.schedule.entity.RegistrationLevel;
import org.carelink.yu.schedule.entity.Schedule;
import org.carelink.yu.schedule.entity.ScheduleSlot;
import org.carelink.yu.schedule.entity.ShiftPeriod;
import org.carelink.yu.schedule.entity.WeekPlan;
import org.carelink.yu.schedule.enums.EnableStatus;
import org.carelink.yu.schedule.enums.ImportFileType;
import org.carelink.yu.schedule.enums.ImportStatus;
import org.carelink.yu.schedule.enums.ScheduleStatus;
import org.carelink.yu.schedule.enums.SlotStatus;
import org.carelink.yu.schedule.enums.WeekPlanSourceType;
import org.carelink.yu.schedule.enums.WeekPlanStatus;
import org.carelink.yu.schedule.mapper.ClinicRoomMapper;
import org.carelink.yu.schedule.mapper.ImportRecordMapper;
import org.carelink.yu.schedule.mapper.ScheduleMapper;
import org.carelink.yu.schedule.mapper.ScheduleSlotMapper;
import org.carelink.yu.schedule.mapper.ShiftPeriodMapper;
import org.carelink.yu.schedule.mapper.WeekPlanMapper;
import org.carelink.yu.schedule.port.ScheduleFilePort;
import org.carelink.yu.schedule.support.IdempotencyService;
import org.carelink.yu.schedule.support.ScheduleErrorCode;
import org.carelink.yu.schedule.support.ScheduleException;
import org.carelink.yu.schedule.support.SpreadsheetCodec;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * 排班批量导入服务（S032、S033、S035、S037、S038）。
 * 列顺序：医生工号、出诊日期、班次编码、诊室编码、号别编码、时段时长、每时段容量、备注。
 */
@Service
@RequiredArgsConstructor
public class ScheduleImportService {

    public static final List<String> TEMPLATE_HEADERS = List.of(
            "医生工号", "出诊日期", "班次编码", "诊室编码", "号别编码", "时段时长", "每时段容量", "备注"
    );
    private static final long MAX_FILE_BYTES = 10L * 1024L * 1024L;
    private static final int MAX_ROWS = 5000;
    private static final int DEFAULT_SLOT_DURATION = 15;
    private static final int DEFAULT_CAPACITY = 1;

    private final ImportRecordMapper importRecordMapper;
    private final WeekPlanMapper weekPlanMapper;
    private final ScheduleMapper scheduleMapper;
    private final ScheduleSlotMapper scheduleSlotMapper;
    private final ClinicRoomMapper clinicRoomMapper;
    private final ShiftPeriodMapper shiftPeriodMapper;
    private final DoctorMapper doctorMapper;
    private final DoctorService doctorService;
    private final LevelService levelService;
    private final WeekPlanService weekPlanService;
    private final ScheduleFilePort scheduleFilePort;
    private final IdempotencyService idempotencyService;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;

    private record ValidatedRow(int rowNumber, Long doctorId, Long roomId, Long shiftPeriodId,
                                LocalDate workDate, LocalDateTime startUtc, LocalDateTime endUtc,
                                RegistrationLevel level, int slotDuration, int capacityPerSlot, String remark) {
    }

    private record ValidationOutcome(int totalRows, List<ValidatedRow> validRows,
                                     List<ImportView.ImportRowError> errors) {
    }

    /** S032：生成固定表头的 xlsx 模板二进制内容。 */
    public byte[] generateTemplate() {
        return SpreadsheetCodec.generateTemplateXlsx(TEMPLATE_HEADERS);
    }

    /** S033：上传 xlsx 或 UTF-8 CSV 导入文件（Idempotency-Key 去重，≤10 MB）。 */
    public ImportView upload(Long weekPlanId, MultipartFile file, String idempotencyKey) {
        if (weekPlanId == null || file == null || file.isEmpty()) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "weekPlanId 和非空文件为必填项");
        }
        if (file.getSize() > MAX_FILE_BYTES) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "文件大小不能超过 10 MB");
        }
        String originalName = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().strip();
        ImportFileType fileType = detectFileType(originalName);

        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "读取上传文件失败");
        }
        if (content.length == 0 || content.length > MAX_FILE_BYTES) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "文件为空或超过 10 MB 上限");
        }

        Map<String, Object> payload = Map.of(
                "weekPlanId", weekPlanId,
                "fileName", originalName,
                "size", content.length
        );
        return idempotencyService.execute("S033", idempotencyKey, payload, ImportView.class,
                () -> transactionTemplate.execute(st -> doUpload(weekPlanId, originalName, file.getContentType(), fileType, content)));
    }

    private ImportView doUpload(Long weekPlanId, String fileName, String contentType,
                                ImportFileType fileType, byte[] content) {
        WeekPlan plan = weekPlanMapper.selectById(weekPlanId);
        if (plan == null) {
            throw new ScheduleException(ScheduleErrorCode.NOT_FOUND, "周计划不存在");
        }
        if (plan.getStatus() != WeekPlanStatus.DRAFT) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_PLAN_STATUS, "仅草稿状态的周计划允许上传导入文件");
        }

        LoginUser actor = SecurityUtils.currentUser();
        ScheduleFilePort.StoredFile stored = scheduleFilePort.save(
                content, fileName, contentType, "SCHEDULE_IMPORT", weekPlanId, actor);

        ImportRecord record = new ImportRecord();
        record.setWeekPlanId(weekPlanId);
        record.setFileName(fileName);
        record.setFileUrl(stored.storageName());
        record.setFileType(fileType);
        record.setTotalRows(0);
        record.setSuccessRows(0);
        record.setFailedRows(0);
        record.setStatus(ImportStatus.UPLOADED);
        record.setCreatedBy(actor.userId());
        importRecordMapper.insert(record);

        return toView(record);
    }

    /** S035：查询导入记录详情（含逐行错误，不暴露内部 fileUrl）。 */
    public ImportView getImport(Long importId) {
        return toView(requireRecord(importId));
    }

    /** S037：校验预览导入文件，只写校验结果，不写排班表。 */
    public ImportView preview(Long importId) {
        return transactionTemplate.execute(st -> {
            ImportRecord record = requireRecord(importId);
            if (record.getStatus() == ImportStatus.COMMITTED) {
                throw new ScheduleException(ScheduleErrorCode.SCHEDULE_PLAN_STATUS, "已提交的导入记录不能重复预览");
            }
            WeekPlan plan = weekPlanMapper.selectById(record.getWeekPlanId());
            if (plan == null) {
                throw new ScheduleException(ScheduleErrorCode.NOT_FOUND, "目标周计划不存在");
            }
            if (plan.getStatus() != WeekPlanStatus.DRAFT) {
                throw new ScheduleException(ScheduleErrorCode.SCHEDULE_PLAN_STATUS, "目标周计划不是草稿状态");
            }

            byte[] content = scheduleFilePort.read(record.getFileUrl(), SecurityUtils.currentUser());
            ValidationOutcome outcome = parseAndValidate(plan, record.getFileType(), content);

            boolean valid = outcome.totalRows() > 0 && outcome.errors().isEmpty();
            ImportStatus nextStatus = valid ? ImportStatus.VALID : ImportStatus.INVALID;

            importRecordMapper.update(null, Wrappers.<ImportRecord>lambdaUpdate()
                    .eq(ImportRecord::getId, importId)
                    .set(ImportRecord::getWeekPlanVersion, plan.getVersion())
                    .set(ImportRecord::getTotalRows, outcome.totalRows())
                    .set(ImportRecord::getSuccessRows, outcome.validRows().size())
                    .set(ImportRecord::getFailedRows, outcome.totalRows() - outcome.validRows().size())
                    .set(ImportRecord::getErrorDetail, toErrorJson(outcome.errors()).toString())
                    .set(ImportRecord::getStatus, nextStatus));

            return toView(requireRecord(importId));
        });
    }

    /** S038：提交导入（仅 VALID 状态，复核通过后整体替换周计划草稿，Idempotency-Key 去重）。 */
    public WeekPlanView commit(Long importId, String idempotencyKey) {
        Map<String, Object> payload = Map.of("importId", importId);
        return idempotencyService.execute("S038", idempotencyKey, payload, WeekPlanView.class,
                () -> transactionTemplate.execute(st -> doCommit(importId)));
    }

    private WeekPlanView doCommit(Long importId) {
        ImportRecord record = requireRecord(importId);
        if (record.getStatus() != ImportStatus.VALID) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_IMPORT_INVALID, "仅校验通过（VALID）的导入记录允许提交");
        }
        WeekPlan plan = weekPlanMapper.selectById(record.getWeekPlanId());
        if (plan == null) {
            throw new ScheduleException(ScheduleErrorCode.NOT_FOUND, "目标周计划不存在");
        }
        if (plan.getStatus() != WeekPlanStatus.DRAFT) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_PLAN_STATUS, "仅草稿状态的周计划允许提交导入");
        }
        if (record.getWeekPlanVersion() != null && !Objects.equals(plan.getVersion(), record.getWeekPlanVersion())) {
            throw new ScheduleException(ScheduleErrorCode.CONFLICT, "周计划草稿在预览后已变更，请重新预览再提交");
        }

        LoginUser actor = SecurityUtils.currentUser();
        byte[] content = scheduleFilePort.read(record.getFileUrl(), actor);
        ValidationOutcome outcome = parseAndValidate(plan, record.getFileType(), content);
        if (outcome.totalRows() == 0 || !outcome.errors().isEmpty()) {
            importRecordMapper.update(null, Wrappers.<ImportRecord>lambdaUpdate()
                    .eq(ImportRecord::getId, importId)
                    .set(ImportRecord::getStatus, ImportStatus.INVALID)
                    .set(ImportRecord::getTotalRows, outcome.totalRows())
                    .set(ImportRecord::getSuccessRows, outcome.validRows().size())
                    .set(ImportRecord::getFailedRows, outcome.totalRows() - outcome.validRows().size())
                    .set(ImportRecord::getErrorDetail, toErrorJson(outcome.errors()).toString()));
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_IMPORT_INVALID,
                    "提交前复核发现校验错误，已中止提交", outcome.errors());
        }

        // 整体替换旧草稿
        List<Schedule> oldSchedules = scheduleMapper.selectList(Wrappers.<Schedule>lambdaQuery()
                .eq(Schedule::getWeekPlanId, plan.getId()));
        if (!oldSchedules.isEmpty()) {
            List<Long> oldIds = oldSchedules.stream().map(Schedule::getId).toList();
            scheduleSlotMapper.delete(Wrappers.<ScheduleSlot>lambdaQuery().in(ScheduleSlot::getScheduleId, oldIds));
            scheduleMapper.delete(Wrappers.<Schedule>lambdaQuery().eq(Schedule::getWeekPlanId, plan.getId()));
        }

        for (ValidatedRow row : outcome.validRows()) {
            Schedule s = new Schedule();
            s.setWeekPlanId(plan.getId());
            s.setDoctorId(row.doctorId());
            s.setDepartmentId(plan.getDepartmentId());
            s.setRoomId(row.roomId());
            s.setShiftPeriodId(row.shiftPeriodId());
            s.setWorkDate(row.workDate());
            s.setStartTime(row.startUtc());
            s.setEndTime(row.endUtc());
            s.setSlotDurationMinutes(row.slotDuration());
            s.setCapacityPerSlot(row.capacityPerSlot());
            s.setRegistrationLevelId(row.level().getId());
            s.setRegistrationLevelName(row.level().getRegistrationLevelName());
            s.setRegistrationFee(row.level().getRegistrationFee());
            s.setStatus(ScheduleStatus.DRAFT);
            s.setRemark(row.remark());
            s.setCreatedBy(actor.userId());
            s.setVersion(0);
            scheduleMapper.insert(s);

            LocalDateTime cursor = row.startUtc();
            while (cursor.isBefore(row.endUtc())) {
                LocalDateTime next = cursor.plusMinutes(row.slotDuration());
                ScheduleSlot slot = new ScheduleSlot();
                slot.setScheduleId(s.getId());
                slot.setStartTime(cursor);
                slot.setEndTime(next);
                slot.setCapacity(row.capacityPerSlot());
                slot.setBookedCount(0);
                slot.setHeldCount(0);
                slot.setStatus(SlotStatus.OPEN);
                slot.setVersion(0);
                scheduleSlotMapper.insert(slot);
                cursor = next;
            }
        }

        int updatedPlan = weekPlanMapper.update(null, Wrappers.<WeekPlan>lambdaUpdate()
                .eq(WeekPlan::getId, plan.getId())
                .eq(WeekPlan::getStatus, WeekPlanStatus.DRAFT)
                .eq(WeekPlan::getVersion, plan.getVersion())
                .set(WeekPlan::getSourceType, WeekPlanSourceType.IMPORT)
                .set(WeekPlan::getImportRecordId, importId)
                .set(WeekPlan::getVersion, plan.getVersion() + 1));
        if (updatedPlan == 0) {
            throw new ScheduleException(ScheduleErrorCode.CONFLICT, "周计划版本并发变更，请刷新后重试");
        }

        importRecordMapper.update(null, Wrappers.<ImportRecord>lambdaUpdate()
                .eq(ImportRecord::getId, importId)
                .set(ImportRecord::getStatus, ImportStatus.COMMITTED));

        return weekPlanService.getWeekPlan(plan.getId());
    }

    // ---------------------------------------------------------------- validation

    private ValidationOutcome parseAndValidate(WeekPlan plan, ImportFileType fileType, byte[] content) {
        List<List<String>> rawRows = fileType == ImportFileType.CSV
                ? SpreadsheetCodec.parseCsv(content)
                : SpreadsheetCodec.parseXlsx(content);

        if (rawRows.size() <= 1) {
            return new ValidationOutcome(0, List.of(),
                    List.of(new ImportView.ImportRowError(1, "文件", "导入文件不包含任何数据行")));
        }

        int dataRowCount = rawRows.size() - 1;
        if (dataRowCount > MAX_ROWS) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "导入数据不能超过 5000 行");
        }

        Map<String, ClinicRoom> roomByCode = new HashMap<>();
        for (ClinicRoom room : clinicRoomMapper.selectList(Wrappers.<ClinicRoom>lambdaQuery()
                .eq(ClinicRoom::getDepartmentId, plan.getDepartmentId())
                .eq(ClinicRoom::getStatus, EnableStatus.ENABLED))) {
            roomByCode.put(room.getCode(), room);
        }
        Map<String, ShiftPeriod> shiftByCode = new HashMap<>();
        for (ShiftPeriod shift : shiftPeriodMapper.selectList(Wrappers.<ShiftPeriod>lambdaQuery()
                .eq(ShiftPeriod::getStatus, EnableStatus.ENABLED))) {
            shiftByCode.put(shift.getCode(), shift);
        }

        List<ValidatedRow> validRows = new ArrayList<>();
        List<ImportView.ImportRowError> errors = new ArrayList<>();

        for (int i = 1; i < rawRows.size(); i++) {
            int rowNumber = i + 1;
            List<String> cols = rawRows.get(i);
            String employeeNo = cell(cols, 0);
            String dateStr = cell(cols, 1);
            String shiftCode = cell(cols, 2);
            String roomCode = cell(cols, 3);
            String levelCode = cell(cols, 4);
            String durationStr = cell(cols, 5);
            String capacityStr = cell(cols, 6);
            String remark = cell(cols, 7);

            int errBefore = errors.size();

            // 1. 医生工号与本科室门诊资格
            Long doctorId = null;
            if (employeeNo.isEmpty()) {
                errors.add(new ImportView.ImportRowError(rowNumber, "医生工号", "医生工号不能为空"));
            } else {
                Doctor doc = doctorMapper.selectOne(Wrappers.<Doctor>lambdaQuery()
                        .eq(Doctor::getEmployeeNo, employeeNo));
                if (doc == null) {
                    errors.add(new ImportView.ImportRowError(rowNumber, "医生工号", "未找到工号对应的医生：" + employeeNo));
                } else {
                    try {
                        doctorService.getInDepartment(doc.getId(), plan.getDepartmentId());
                        doctorId = doc.getId();
                    } catch (BusinessException e) {
                        errors.add(new ImportView.ImportRowError(rowNumber, "医生工号", "医生不具备本科室门诊资格：" + employeeNo));
                    }
                }
            }

            // 2. 出诊日期
            LocalDate workDate = null;
            if (dateStr.isEmpty()) {
                errors.add(new ImportView.ImportRowError(rowNumber, "出诊日期", "出诊日期不能为空"));
            } else {
                try {
                    workDate = LocalDate.parse(dateStr);
                    if (workDate.isBefore(plan.getStartDate()) || workDate.isAfter(plan.getEndDate())) {
                        errors.add(new ImportView.ImportRowError(rowNumber, "出诊日期", "日期超出周计划起止范围"));
                    }
                } catch (DateTimeException e) {
                    errors.add(new ImportView.ImportRowError(rowNumber, "出诊日期", "日期格式须为 YYYY-MM-DD"));
                }
            }

            // 3. 班次编码
            ShiftPeriod shift = null;
            if (shiftCode.isEmpty()) {
                errors.add(new ImportView.ImportRowError(rowNumber, "班次编码", "班次编码不能为空"));
            } else {
                shift = shiftByCode.get(shiftCode);
                if (shift == null) {
                    errors.add(new ImportView.ImportRowError(rowNumber, "班次编码", "班次不存在或已停用：" + shiftCode));
                }
            }

            // 4. 诊室编码
            ClinicRoom room = null;
            if (roomCode.isEmpty()) {
                errors.add(new ImportView.ImportRowError(rowNumber, "诊室编码", "诊室编码不能为空"));
            } else {
                room = roomByCode.get(roomCode);
                if (room == null) {
                    errors.add(new ImportView.ImportRowError(rowNumber, "诊室编码", "本科室未找到启用诊室：" + roomCode));
                }
            }

            // 5. 号别编码与取价
            RegistrationLevel level = null;
            if (levelCode.isEmpty()) {
                errors.add(new ImportView.ImportRowError(rowNumber, "号别编码", "号别编码不能为空"));
            } else {
                try {
                    level = levelService.requireEnabledByCode(levelCode);
                } catch (ScheduleException e) {
                    errors.add(new ImportView.ImportRowError(rowNumber, "号别编码", e.getMessage()));
                }
            }

            // 6. 时段时长与容量
            int slotDuration = DEFAULT_SLOT_DURATION;
            if (!durationStr.isEmpty()) {
                try {
                    slotDuration = Integer.parseInt(durationStr);
                    if (slotDuration <= 0) {
                        errors.add(new ImportView.ImportRowError(rowNumber, "时段时长", "时段时长必须为正整数"));
                    }
                } catch (NumberFormatException e) {
                    errors.add(new ImportView.ImportRowError(rowNumber, "时段时长", "时段时长须为整数"));
                }
            }
            int capacity = DEFAULT_CAPACITY;
            if (!capacityStr.isEmpty()) {
                try {
                    capacity = Integer.parseInt(capacityStr);
                    if (capacity <= 0) {
                        errors.add(new ImportView.ImportRowError(rowNumber, "每时段容量", "每时段容量必须为正整数"));
                    }
                } catch (NumberFormatException e) {
                    errors.add(new ImportView.ImportRowError(rowNumber, "每时段容量", "每时段容量须为整数"));
                }
            }
            if (remark.length() > 500) {
                errors.add(new ImportView.ImportRowError(rowNumber, "备注", "备注长度不能超过 500"));
            }

            if (errors.size() > errBefore) {
                continue;
            }

            // 7. 班次起止时间、整除与冲突校验
            ZonedDateTime localStart = ZonedDateTime.of(workDate, shift.getStartTime(), WeekPlanService.HOSPITAL_ZONE);
            LocalDate endDate = Boolean.TRUE.equals(shift.getCrossDay()) ? workDate.plusDays(1) : workDate;
            ZonedDateTime localEnd = ZonedDateTime.of(endDate, shift.getEndTime(), WeekPlanService.HOSPITAL_ZONE);
            LocalDateTime startUtc = LocalDateTime.ofInstant(localStart.toInstant(), ZoneOffset.UTC);
            LocalDateTime endUtc = LocalDateTime.ofInstant(localEnd.toInstant(), ZoneOffset.UTC);
            long totalSeconds = Duration.between(startUtc, endUtc).getSeconds();
            if (totalSeconds <= 0 || totalSeconds % ((long) slotDuration * 60L) != 0) {
                errors.add(new ImportView.ImportRowError(rowNumber, "时段时长", "班次时长必须能被时段时长整除"));
                continue;
            }

            // 文件内重叠冲突
            boolean intraConflict = false;
            for (ValidatedRow prev : validRows) {
                if (prev.startUtc().isBefore(endUtc) && prev.endUtc().isAfter(startUtc)) {
                    if (prev.doctorId().equals(doctorId)) {
                        errors.add(new ImportView.ImportRowError(rowNumber, "医生工号",
                                "与第 " + prev.rowNumber() + " 行同一医生时间重叠"));
                        intraConflict = true;
                        break;
                    }
                    if (prev.roomId().equals(room.getId())) {
                        errors.add(new ImportView.ImportRowError(rowNumber, "诊室编码",
                                "与第 " + prev.rowNumber() + " 行同一诊室时间重叠"));
                        intraConflict = true;
                        break;
                    }
                }
            }
            if (intraConflict) {
                continue;
            }

            // 跨周计划/跨科室已发布排班冲突
            Long finalDocId = doctorId;
            Long finalRoomId = room.getId();
            long externalConflict = scheduleMapper.selectCount(Wrappers.<Schedule>lambdaQuery()
                    .ne(Schedule::getWeekPlanId, plan.getId())
                    .eq(Schedule::getStatus, ScheduleStatus.PUBLISHED)
                    .lt(Schedule::getStartTime, endUtc)
                    .gt(Schedule::getEndTime, startUtc)
                    .and(q -> q.eq(Schedule::getDoctorId, finalDocId).or().eq(Schedule::getRoomId, finalRoomId)));
            if (externalConflict > 0) {
                errors.add(new ImportView.ImportRowError(rowNumber, "出诊日期", "与跨科室已发布班次存在医生或诊室时间重叠"));
                continue;
            }

            validRows.add(new ValidatedRow(
                    rowNumber, doctorId, room.getId(), shift.getId(), workDate,
                    startUtc, endUtc, level, slotDuration, capacity, remark.isEmpty() ? null : remark));
        }

        return new ValidationOutcome(dataRowCount, validRows, errors);
    }

    private ImportRecord requireRecord(Long importId) {
        if (importId == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "importId 不能为空");
        }
        ImportRecord record = importRecordMapper.selectById(importId);
        if (record == null) {
            throw new ScheduleException(ScheduleErrorCode.NOT_FOUND, "导入记录不存在");
        }
        return record;
    }

    private static ImportFileType detectFileType(String fileName) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".xlsx")) {
            return ImportFileType.EXCEL;
        }
        if (lower.endsWith(".csv")) {
            return ImportFileType.CSV;
        }
        throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "仅支持 .xlsx 或 UTF-8 .csv 文件");
    }

    private static String cell(List<String> cols, int index) {
        if (index >= cols.size() || cols.get(index) == null) {
            return "";
        }
        return cols.get(index).strip();
    }

    private ArrayNode toErrorJson(List<ImportView.ImportRowError> errors) {
        ArrayNode arr = objectMapper.createArrayNode();
        for (var e : errors) {
            ObjectNode n = arr.addObject();
            n.put("rowNumber", e.rowNumber());
            n.put("column", e.column());
            n.put("message", e.message());
        }
        return arr;
    }

    private ImportView toView(ImportRecord record) {
        List<ImportView.ImportRowError> errors = new ArrayList<>();
        JsonNode detail = record.getErrorDetail();
        if (detail != null && detail.isArray()) {
            for (JsonNode n : detail) {
                errors.add(new ImportView.ImportRowError(
                        n.path("rowNumber").asInt(0),
                        n.path("column").asText(""),
                        n.path("message").asText("")));
            }
        }
        return new ImportView(
                record.getId(),
                record.getWeekPlanId(),
                record.getFileName(),
                record.getStatus(),
                record.getTotalRows() == null ? 0 : record.getTotalRows(),
                record.getSuccessRows() == null ? 0 : record.getSuccessRows(),
                record.getFailedRows() == null ? 0 : record.getFailedRows(),
                errors
        );
    }
}
