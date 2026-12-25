package org.carelink.yu.schedule.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.PageResult;
import org.carelink.yu.auth.SecurityUtils;
import org.carelink.yu.medicalstaff.DepartmentService;
import org.carelink.yu.medicalstaff.DoctorService;
import org.carelink.yu.schedule.dto.RuleCreateRequest;
import org.carelink.yu.schedule.dto.RuleStatusRequest;
import org.carelink.yu.schedule.dto.RuleUpdateRequest;
import org.carelink.yu.schedule.dto.RuleView;
import org.carelink.yu.schedule.entity.ClinicRoom;
import org.carelink.yu.schedule.entity.ScheduleRule;
import org.carelink.yu.schedule.entity.ShiftPeriod;
import org.carelink.yu.schedule.enums.EnableStatus;
import org.carelink.yu.schedule.enums.RuleParseStatus;
import org.carelink.yu.schedule.mapper.ClinicRoomMapper;
import org.carelink.yu.schedule.mapper.ScheduleRuleMapper;
import org.carelink.yu.schedule.mapper.ShiftPeriodMapper;
import org.carelink.yu.schedule.port.ScheduleAiPort;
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
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.IsoFields;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 排班规则管理与 AI 解析服务（S009～S014）。
 */
@Service
@RequiredArgsConstructor
public class ScheduleRuleService {

    private static final Pattern ISO_WEEK_PATTERN = Pattern.compile("^(\\d{4})-W(0[1-9]|[1-4]\\d|5[0-3])$");

    private final ScheduleRuleMapper scheduleRuleMapper;
    private final ClinicRoomMapper clinicRoomMapper;
    private final ShiftPeriodMapper shiftPeriodMapper;
    private final DepartmentService departmentService;
    private final DoctorService doctorService;
    private final ScheduleAiPort scheduleAiPort;
    private final IdempotencyService idempotencyService;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;

    /** S009：分页查询排班规则。 */
    public PageResult<RuleView> list(Long departmentId, String weekCode, EnableStatus status,
                                     String keyword, Integer page, Integer size) {
        int p = PageSupport.page(page);
        int s = PageSupport.size(size);
        var query = Wrappers.<ScheduleRule>lambdaQuery()
                .eq(departmentId != null, ScheduleRule::getDepartmentId, departmentId)
                .eq(weekCode != null && !weekCode.isBlank(), ScheduleRule::getWeekCode,
                        weekCode == null ? null : weekCode.strip())
                .eq(status != null, ScheduleRule::getStatus, status)
                .orderByDesc(ScheduleRule::getId);
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.strip();
            query.and(q -> q.like(ScheduleRule::getName, kw).or().like(ScheduleRule::getContentText, kw));
        }
        Page<ScheduleRule> mpPage = scheduleRuleMapper.selectPage(new Page<>(p, s), query);
        return new PageResult<>(mpPage.getRecords().stream().map(ScheduleRuleService::toView).toList(),
                p, s, mpPage.getTotal());
    }

    /** S010：查询规则详情（含 parsedRule）。 */
    public RuleView get(Long ruleId) {
        return toView(requireRule(ruleId));
    }

    /** S011：新增排班规则（Idempotency-Key 去重，初始 parseStatus=PENDING）。 */
    public RuleView create(RuleCreateRequest request, String idempotencyKey) {
        if (request == null || request.departmentId() == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "departmentId 不能为空");
        }
        String name = validateName(request.name());
        String contentText = validateContent(request.contentText());
        String weekCode = validateIsoWeek(request.weekCode());
        RuleCreateRequest normalized = new RuleCreateRequest(name, request.departmentId(), weekCode, contentText);

        return idempotencyService.execute("S011", idempotencyKey, normalized, RuleView.class,
                () -> transactionTemplate.execute(st -> doCreate(normalized)));
    }

    private RuleView doCreate(RuleCreateRequest req) {
        requireEnabledDepartment(req.departmentId());
        ScheduleRule existing = scheduleRuleMapper.selectOne(Wrappers.<ScheduleRule>lambdaQuery()
                .eq(ScheduleRule::getDepartmentId, req.departmentId())
                .eq(ScheduleRule::getWeekCode, req.weekCode())
                .eq(ScheduleRule::getName, req.name()));
        if (existing != null) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_DUPLICATE, "同科室同周已存在同名规则");
        }

        ScheduleRule entity = new ScheduleRule();
        entity.setName(req.name());
        entity.setDepartmentId(req.departmentId());
        entity.setWeekCode(req.weekCode());
        entity.setContentText(req.contentText());
        entity.setParseStatus(RuleParseStatus.PENDING);
        entity.setStatus(EnableStatus.ENABLED);
        entity.setVersion(0);
        entity.setCreatedBy(SecurityUtils.userId());
        try {
            scheduleRuleMapper.insert(entity);
        } catch (DuplicateKeyException e) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_DUPLICATE, "同科室同周已存在同名规则");
        }
        return toView(requireRule(entity.getId()));
    }

    /** S012：更新排班规则，修改原文自动清除旧解析结果并重置为 PENDING。 */
    @Transactional
    public RuleView update(Long ruleId, RuleUpdateRequest request) {
        if (request == null || request.version() == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "请求体和 version 不能为空");
        }
        String name = validateName(request.name());
        String contentText = validateContent(request.contentText());

        ScheduleRule entity = requireRule(ruleId);
        if (!Objects.equals(entity.getVersion(), request.version())) {
            throw new ScheduleException(ScheduleErrorCode.CONFLICT, "规则版本已变更，请刷新后重试");
        }
        ScheduleRule conflict = scheduleRuleMapper.selectOne(Wrappers.<ScheduleRule>lambdaQuery()
                .eq(ScheduleRule::getDepartmentId, entity.getDepartmentId())
                .eq(ScheduleRule::getWeekCode, entity.getWeekCode())
                .eq(ScheduleRule::getName, name)
                .ne(ScheduleRule::getId, ruleId));
        if (conflict != null) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_DUPLICATE, "同科室同周已存在同名规则");
        }

        boolean contentChanged = !Objects.equals(entity.getContentText(), contentText);
        var update = Wrappers.<ScheduleRule>lambdaUpdate()
                .eq(ScheduleRule::getId, ruleId)
                .eq(ScheduleRule::getVersion, entity.getVersion())
                .set(ScheduleRule::getName, name)
                .set(ScheduleRule::getContentText, contentText)
                .set(ScheduleRule::getVersion, entity.getVersion() + 1);
        if (contentChanged) {
            update.set(ScheduleRule::getParsedRule, null)
                    .set(ScheduleRule::getParseStatus, RuleParseStatus.PENDING)
                    .set(ScheduleRule::getParseMessage, null)
                    .set(ScheduleRule::getModelVersion, null)
                    .set(ScheduleRule::getPromptVersion, null)
                    .set(ScheduleRule::getAiRequestId, null)
                    .set(ScheduleRule::getParsedAt, null);
        }
        int rows = scheduleRuleMapper.update(null, update);
        if (rows == 0) {
            throw new ScheduleException(ScheduleErrorCode.CONFLICT, "规则版本已变更，请刷新后重试");
        }
        return toView(requireRule(ruleId));
    }

    /** S013：启停排班规则（禁用取代删除，校验 version）。 */
    @Transactional
    public RuleView updateStatus(Long ruleId, RuleStatusRequest request) {
        if (request == null || request.version() == null || request.status() == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "status 和 version 不能为空");
        }
        EnableStatus status;
        try {
            status = EnableStatus.valueOf(request.status().strip());
        } catch (IllegalArgumentException e) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "status 须为 ENABLED 或 DISABLED");
        }
        ScheduleRule entity = requireRule(ruleId);
        if (!Objects.equals(entity.getVersion(), request.version())) {
            throw new ScheduleException(ScheduleErrorCode.CONFLICT, "规则版本已变更，请刷新后重试");
        }
        int rows = scheduleRuleMapper.update(null, Wrappers.<ScheduleRule>lambdaUpdate()
                .eq(ScheduleRule::getId, ruleId)
                .eq(ScheduleRule::getVersion, entity.getVersion())
                .set(ScheduleRule::getStatus, status)
                .set(ScheduleRule::getVersion, entity.getVersion() + 1));
        if (rows == 0) {
            throw new ScheduleException(ScheduleErrorCode.CONFLICT, "规则版本已变更，请刷新后重试");
        }
        return toView(requireRule(ruleId));
    }

    /**
     * S014：组织脱敏输入调用公共 AI（AI-002），校验输出后将代号反查为院内 ID 落库 parsedRule。
     */
    public RuleView parse(Long ruleId, String idempotencyKey) {
        ScheduleRule snapshot = requireRule(ruleId);
        Map<String, Object> payload = Map.of("ruleId", ruleId, "version", snapshot.getVersion());
        return idempotencyService.execute("S014", idempotencyKey, payload, RuleView.class,
                () -> transactionTemplate.execute(st -> doParse(ruleId)));
    }

    private RuleView doParse(Long ruleId) {
        ScheduleRule rule = requireRule(ruleId);
        if (rule.getStatus() != EnableStatus.ENABLED) {
            throw new ScheduleException(ScheduleErrorCode.UNPROCESSABLE, "已停用的规则不能执行解析");
        }
        LocalDate[] weekBounds = resolveIsoWeekBounds(rule.getWeekCode());
        LocalDate weekStart = weekBounds[0];
        LocalDate weekEnd = weekBounds[1];

        DepartmentService.DepartmentView dept = requireEnabledDepartment(rule.getDepartmentId());

        // 1. 收集候选资源并做脱敏代号映射
        var doctorPage = doctorService.search(new DoctorService.DoctorFilter(
                null, List.of(rule.getDepartmentId()), true, null, true, 1, 100));
        List<DoctorService.DoctorBrief> doctors = doctorPage.items();
        List<ClinicRoom> rooms = clinicRoomMapper.selectList(Wrappers.<ClinicRoom>lambdaQuery()
                .eq(ClinicRoom::getDepartmentId, rule.getDepartmentId())
                .eq(ClinicRoom::getStatus, EnableStatus.ENABLED)
                .orderByAsc(ClinicRoom::getSortOrder)
                .orderByAsc(ClinicRoom::getId));
        List<ShiftPeriod> shifts = shiftPeriodMapper.selectList(Wrappers.<ShiftPeriod>lambdaQuery()
                .eq(ShiftPeriod::getStatus, EnableStatus.ENABLED)
                .orderByAsc(ShiftPeriod::getSortOrder)
                .orderByAsc(ShiftPeriod::getId));

        if (doctors.isEmpty() || rooms.isEmpty() || shifts.isEmpty()) {
            return markParseFailed(rule, "科室缺少具备门诊资格的医生、启用诊室或启用班次，无法解析");
        }

        // 检查候选医生姓名唯一性（无法脱敏则不调用 AI）
        Set<String> seenNames = new HashSet<>();
        for (var doc : doctors) {
            String dName = doc.doctorName() == null ? "" : doc.doctorName().strip();
            if (!dName.isEmpty() && !seenNames.add(dName)) {
                throw new ScheduleException(ScheduleErrorCode.UNPROCESSABLE,
                        "本科室存在重名医生「" + dName + "」，请管理员澄清后再解析");
            }
        }

        Map<String, Long> docAliasToId = new LinkedHashMap<>();
        Map<String, Long> roomAliasToId = new LinkedHashMap<>();
        Map<String, Long> shiftAliasToId = new LinkedHashMap<>();
        List<Map.Entry<String, String>> replacements = new ArrayList<>();

        List<Map<String, Object>> aiDoctors = new ArrayList<>();
        int dIdx = 1;
        for (var doc : doctors) {
            String alias = "D" + dIdx++;
            docAliasToId.put(alias, doc.doctorId());
            aiDoctors.add(Map.of("doctorId", alias));
            if (doc.doctorName() != null && !doc.doctorName().isBlank()) {
                replacements.add(Map.entry(doc.doctorName().strip(), alias));
            }
        }

        List<Map<String, Object>> aiRooms = new ArrayList<>();
        int rIdx = 1;
        for (ClinicRoom room : rooms) {
            String alias = "R" + rIdx++;
            roomAliasToId.put(alias, room.getId());
            aiRooms.add(Map.of("roomId", alias));
            replacements.add(Map.entry(room.getName(), alias));
            replacements.add(Map.entry(room.getCode(), alias));
        }

        List<Map<String, Object>> aiShifts = new ArrayList<>();
        int sIdx = 1;
        for (ShiftPeriod shift : shifts) {
            String alias = "B" + sIdx++;
            shiftAliasToId.put(alias, shift.getId());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("shiftPeriodId", alias);
            item.put("name", shift.getName());
            item.put("startTime", shift.getStartTime().toString());
            item.put("endTime", shift.getEndTime().toString());
            item.put("crossDay", Boolean.TRUE.equals(shift.getCrossDay()));
            aiShifts.add(item);
            replacements.add(Map.entry(shift.getCode(), alias));
        }

        if (dept.departmentName() != null && !dept.departmentName().isBlank()) {
            replacements.add(Map.entry(dept.departmentName(), "K1"));
        }

        String sanitizedText = sanitizeText(rule.getContentText(), replacements);

        String requestId = "sch-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        Map<String, Object> aiInput = new LinkedHashMap<>();
        aiInput.put("contentText", sanitizedText);
        aiInput.put("weekCode", rule.getWeekCode());
        aiInput.put("weekStartDate", weekStart.toString());
        aiInput.put("weekEndDate", weekEnd.toString());
        aiInput.put("departmentId", "K1");
        aiInput.put("doctors", aiDoctors);
        aiInput.put("shiftPeriods", aiShifts);
        aiInput.put("rooms", aiRooms);

        ScheduleAiPort.AiStructuredResponse aiResp;
        try {
            aiResp = scheduleAiPort.structured(
                    new ScheduleAiPort.AiStructuredRequest(requestId, "SCHEDULE_RULE_PARSE", "1", aiInput));
        } catch (ScheduleException e) {
            markParseFailed(rule, e.getMessage());
            throw e;
        } catch (RuntimeException e) {
            markParseFailed(rule, "公共 AI 调用异常：" + e.getMessage());
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_AI_UNAVAILABLE, "公共 AI 不可用，规则解析失败");
        }

        // 2. 校验 AI 返回结构并反查为院内真实 ID
        try {
            ObjectNode resolved = validateAndResolveOutput(
                    aiResp == null ? null : aiResp.output(),
                    weekStart, weekEnd, docAliasToId, roomAliasToId, shiftAliasToId);

            scheduleRuleMapper.update(null, Wrappers.<ScheduleRule>lambdaUpdate()
                    .eq(ScheduleRule::getId, ruleId)
                    .eq(ScheduleRule::getVersion, rule.getVersion())
                    .set(ScheduleRule::getParsedRule, resolved.toString())
                    .set(ScheduleRule::getParseStatus, RuleParseStatus.SUCCESS)
                    .set(ScheduleRule::getParseMessage, null)
                    .set(ScheduleRule::getModelVersion, aiResp.modelVersion())
                    .set(ScheduleRule::getPromptVersion, aiResp.promptVersion())
                    .set(ScheduleRule::getAiRequestId, requestId)
                    .set(ScheduleRule::getParsedAt, LocalDateTime.now(ZoneOffset.UTC))
                    .set(ScheduleRule::getVersion, rule.getVersion() + 1));
            return toView(requireRule(ruleId));
        } catch (IllegalArgumentException e) {
            return markParseFailed(rule, e.getMessage());
        }
    }

    private RuleView markParseFailed(ScheduleRule rule, String message) {
        String truncated = message == null ? "规则解析失败"
                : (message.length() > 500 ? message.substring(0, 500) : message);
        scheduleRuleMapper.update(null, Wrappers.<ScheduleRule>lambdaUpdate()
                .eq(ScheduleRule::getId, rule.getId())
                .set(ScheduleRule::getParseStatus, RuleParseStatus.FAILED)
                .set(ScheduleRule::getParseMessage, truncated));
        return toView(requireRule(rule.getId()));
    }

    /** 按最长的原词优先替换为脱敏代号，确保不泄露姓名/编码。 */
    public static String sanitizeText(String text, List<Map.Entry<String, String>> replacements) {
        String result = text;
        List<Map.Entry<String, String>> sorted = new ArrayList<>(replacements);
        sorted.sort(Comparator.comparingInt((Map.Entry<String, String> e) -> e.getKey().length()).reversed());
        for (var entry : sorted) {
            if (!entry.getKey().isEmpty()) {
                result = result.replace(entry.getKey(), entry.getValue());
            }
        }
        return result;
    }

    private ObjectNode validateAndResolveOutput(JsonNode output, LocalDate weekStart, LocalDate weekEnd,
                                                Map<String, Long> docAliasToId,
                                                Map<String, Long> roomAliasToId,
                                                Map<String, Long> shiftAliasToId) {
        if (output == null || !output.isObject()) {
            throw new IllegalArgumentException("AI 返回结果为空或不是对象");
        }
        ObjectNode resolved = objectMapper.createObjectNode();
        resolved.put("schemaVersion", output.path("schemaVersion").asText("1"));

        // requirements
        ArrayNode reqOut = resolved.putArray("requirements");
        JsonNode reqIn = output.path("requirements");
        if (reqIn.isArray()) {
            for (JsonNode item : reqIn) {
                LocalDate date = parseAndCheckDate(item.path("date").asText(null), weekStart, weekEnd);
                Long shiftId = requireAlias(shiftAliasToId, item.path("shiftPeriodId").asText(null), "班次");
                int doctorCount = item.path("doctorCount").asInt(0);
                if (doctorCount <= 0) {
                    throw new IllegalArgumentException("需求人数 doctorCount 必须为正整数");
                }
                List<Long> roomIds = resolveAliasList(item.path("roomIds"), roomAliasToId, "诊室");
                List<Long> eligibleDocs = resolveAliasList(item.path("eligibleDoctorIds"), docAliasToId, "医生");
                if (roomIds.isEmpty() || eligibleDocs.isEmpty()) {
                    throw new IllegalArgumentException("排班需求缺少候选诊室或候选医生");
                }
                if (doctorCount > roomIds.size() || doctorCount > eligibleDocs.size()) {
                    throw new IllegalArgumentException("需求人数超出可用诊室或候选医生数量");
                }
                ObjectNode rNode = reqOut.addObject();
                rNode.put("date", date.toString());
                rNode.put("shiftPeriodId", String.valueOf(shiftId));
                rNode.put("doctorCount", doctorCount);
                ArrayNode rArr = rNode.putArray("roomIds");
                roomIds.forEach(id -> rArr.add(String.valueOf(id)));
                ArrayNode dArr = rNode.putArray("eligibleDoctorIds");
                eligibleDocs.forEach(id -> dArr.add(String.valueOf(id)));
            }
        }

        // fixedAssignments
        ArrayNode fixedOut = resolved.putArray("fixedAssignments");
        Set<String> fixedDocKeys = new HashSet<>();
        Set<String> fixedRoomKeys = new HashSet<>();
        JsonNode fixedIn = output.path("fixedAssignments");
        if (fixedIn.isArray()) {
            for (JsonNode item : fixedIn) {
                LocalDate date = parseAndCheckDate(item.path("date").asText(null), weekStart, weekEnd);
                Long docId = requireAlias(docAliasToId, item.path("doctorId").asText(null), "医生");
                Long shiftId = requireAlias(shiftAliasToId, item.path("shiftPeriodId").asText(null), "班次");
                Long roomId = requireAlias(roomAliasToId, item.path("roomId").asText(null), "诊室");
                if (!fixedDocKeys.add(date + "|" + shiftId + "|" + docId)) {
                    throw new IllegalArgumentException("固定安排中同一医生在同一日班次重复");
                }
                if (!fixedRoomKeys.add(date + "|" + shiftId + "|" + roomId)) {
                    throw new IllegalArgumentException("固定安排中同一诊室在同一日班次重复");
                }
                ObjectNode fNode = fixedOut.addObject();
                fNode.put("date", date.toString());
                fNode.put("doctorId", String.valueOf(docId));
                fNode.put("shiftPeriodId", String.valueOf(shiftId));
                fNode.put("roomId", String.valueOf(roomId));
            }
        }

        // doctorConstraints
        ArrayNode dcOut = resolved.putArray("doctorConstraints");
        JsonNode dcIn = output.path("doctorConstraints");
        if (dcIn.isArray()) {
            for (JsonNode item : dcIn) {
                Long docId = requireAlias(docAliasToId, item.path("doctorId").asText(null), "医生");
                ObjectNode cNode = dcOut.addObject();
                cNode.put("doctorId", String.valueOf(docId));
                if (item.has("unavailableDates") && item.get("unavailableDates").isArray()) {
                    ArrayNode uArr = cNode.putArray("unavailableDates");
                    for (JsonNode dNode : item.get("unavailableDates")) {
                        LocalDate uDate = parseAndCheckDate(dNode.asText(null), weekStart, weekEnd);
                        uArr.add(uDate.toString());
                    }
                }
                copyPositiveInt(item, cNode, "maxShiftsPerWeek");
                copyPositiveInt(item, cNode, "maxShiftsPerDay");
                copyPositiveInt(item, cNode, "maxConsecutiveDays");
            }
        }

        // generationDefaults
        JsonNode defIn = output.path("generationDefaults");
        ObjectNode defOut = resolved.putObject("generationDefaults");
        defOut.put("maxShiftsPerWeek", Math.max(1, defIn.path("maxShiftsPerWeek").asInt(5)));
        defOut.put("maxShiftsPerDay", Math.max(1, defIn.path("maxShiftsPerDay").asInt(1)));
        defOut.put("maxConsecutiveDays", Math.max(1, defIn.path("maxConsecutiveDays").asInt(5)));
        defOut.put("slotDurationMinutes", Math.max(1, defIn.path("slotDurationMinutes").asInt(15)));
        defOut.put("capacityPerSlot", Math.max(1, defIn.path("capacityPerSlot").asInt(1)));
        defOut.put("balance", defIn.path("balance").asBoolean(true));

        if (reqOut.isEmpty() && fixedOut.isEmpty()) {
            throw new IllegalArgumentException("解析结果未包含任何排班需求或固定安排");
        }
        return resolved;
    }

    private static void copyPositiveInt(JsonNode from, ObjectNode to, String field) {
        if (from.has(field) && !from.get(field).isNull()) {
            int val = from.get(field).asInt(-1);
            if (val <= 0) {
                throw new IllegalArgumentException(field + " 必须为正整数");
            }
            to.put(field, val);
        }
    }

    private static LocalDate parseAndCheckDate(String raw, LocalDate start, LocalDate end) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("日期不能为空");
        }
        LocalDate date;
        try {
            date = LocalDate.parse(raw.strip());
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("日期格式错误：" + raw);
        }
        if (date.isBefore(start) || date.isAfter(end)) {
            throw new IllegalArgumentException("日期越周：" + date + " 不在 [" + start + ", " + end + "] 内");
        }
        return date;
    }

    private static Long requireAlias(Map<String, Long> map, String alias, String label) {
        if (alias == null || !map.containsKey(alias)) {
            throw new IllegalArgumentException("未知的" + label + "代号：" + alias);
        }
        return map.get(alias);
    }

    private static List<Long> resolveAliasList(JsonNode arrayNode, Map<String, Long> map, String label) {
        if (arrayNode == null || !arrayNode.isArray()) {
            return List.of();
        }
        List<Long> ids = new ArrayList<>();
        for (JsonNode n : arrayNode) {
            Long id = requireAlias(map, n.asText(null), label);
            if (!ids.contains(id)) {
                ids.add(id);
            }
        }
        return ids;
    }

    private ScheduleRule requireRule(Long ruleId) {
        if (ruleId == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "ruleId 不能为空");
        }
        ScheduleRule rule = scheduleRuleMapper.selectById(ruleId);
        if (rule == null) {
            throw new ScheduleException(ScheduleErrorCode.NOT_FOUND, "排班规则不存在");
        }
        return rule;
    }

    private DepartmentService.DepartmentView requireEnabledDepartment(Long departmentId) {
        try {
            DepartmentService.DepartmentView dept = departmentService.get(departmentId);
            if (!DepartmentService.ENABLED.equals(dept.status())) {
                throw new ScheduleException(ScheduleErrorCode.UNPROCESSABLE, "科室已停用");
            }
            return dept;
        } catch (BusinessException e) {
            throw new ScheduleException(ScheduleErrorCode.UNPROCESSABLE, "科室不存在");
        }
    }

    private static String validateName(String name) {
        String s = name == null ? "" : name.strip();
        if (s.isEmpty() || s.length() > 100) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "规则名称长度须为 1～100");
        }
        return s;
    }

    private static String validateContent(String content) {
        String s = content == null ? "" : content.strip();
        if (s.isEmpty()) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "规则原文不能为空");
        }
        return s;
    }

    private static String validateIsoWeek(String weekCode) {
        resolveIsoWeekBounds(weekCode);
        return weekCode.strip();
    }

    private static LocalDate[] resolveIsoWeekBounds(String weekCode) {
        if (weekCode == null || weekCode.isBlank()) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "weekCode 不能为空");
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
            return new LocalDate[]{startDate, startDate.plusDays(6)};
        } catch (DateTimeException e) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "无效的 ISO 周：" + trimmed);
        }
    }

    public static RuleView toView(ScheduleRule entity) {
        return new RuleView(
                entity.getId(),
                entity.getName(),
                entity.getDepartmentId(),
                entity.getWeekCode(),
                entity.getContentText(),
                entity.getParseStatus(),
                entity.getParseMessage(),
                entity.getParsedRule(),
                entity.getStatus(),
                entity.getVersion()
        );
    }
}
