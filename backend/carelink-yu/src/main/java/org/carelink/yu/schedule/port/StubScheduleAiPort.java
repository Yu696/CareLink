package org.carelink.yu.schedule.port;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AI-002（SCHEDULE_RULE_PARSE）本地可测默认桩：
 * 按 04 文档第 8 节的脱敏输入结构解析常见代号（D1/R1/B1、周一～周日、每人本周最多 N 班），
 * 输出 schemaVersion="1" 的标准结构化 JSON，保证在公共 AI 尚未接入时本地可完整跑通 S014 与 S021。
 */
@Component
@RequiredArgsConstructor
public class StubScheduleAiPort implements ScheduleAiPort {

    private static final Pattern MAX_WEEK_PATTERN = Pattern.compile("最多\\s*(\\d+)\\s*班");
    private static final Pattern DOC_TOKEN = Pattern.compile("\\b(D\\d+)\\b");
    private static final Pattern ROOM_TOKEN = Pattern.compile("\\b(R\\d+)\\b");
    private static final Pattern SHIFT_TOKEN = Pattern.compile("\\b(B\\d+)\\b");

    private static final Map<String, Integer> WEEKDAY_OFFSET = new LinkedHashMap<>();
    static {
        WEEKDAY_OFFSET.put("周一", 0);
        WEEKDAY_OFFSET.put("周二", 1);
        WEEKDAY_OFFSET.put("周三", 2);
        WEEKDAY_OFFSET.put("周四", 3);
        WEEKDAY_OFFSET.put("周五", 4);
        WEEKDAY_OFFSET.put("周六", 5);
        WEEKDAY_OFFSET.put("周日", 6);
        WEEKDAY_OFFSET.put("周天", 6);
    }

    private final ObjectMapper objectMapper;

    @Override
    @SuppressWarnings("unchecked")
    public AiStructuredResponse structured(AiStructuredRequest request) {
        Map<String, Object> input = request.input();
        String text = String.valueOf(input.getOrDefault("contentText", ""));
        LocalDate weekStart = LocalDate.parse(String.valueOf(input.get("weekStartDate")));

        List<String> doctorIds = extractIds((List<Map<String, Object>>) input.get("doctors"), "doctorId");
        List<String> roomIds = extractIds((List<Map<String, Object>>) input.get("rooms"), "roomId");
        List<Map<String, Object>> shifts = (List<Map<String, Object>>) input.getOrDefault("shiftPeriods", List.of());
        List<String> shiftIds = extractIds(shifts, "shiftPeriodId");

        String targetDoctor = firstMatch(DOC_TOKEN, text, doctorIds.isEmpty() ? null : doctorIds.get(0));
        String targetRoom = firstMatch(ROOM_TOKEN, text, roomIds.isEmpty() ? null : roomIds.get(0));
        String targetShift = resolveShift(text, shifts, shiftIds);

        List<LocalDate> dates = new ArrayList<>();
        for (var entry : WEEKDAY_OFFSET.entrySet()) {
            if (text.contains(entry.getKey())) {
                LocalDate d = weekStart.plusDays(entry.getValue());
                if (!dates.contains(d)) {
                    dates.add(d);
                }
            }
        }
        if (dates.isEmpty()) {
            dates.add(weekStart);
        }

        int maxPerWeek = 5;
        Matcher maxMatcher = MAX_WEEK_PATTERN.matcher(text);
        if (maxMatcher.find()) {
            maxPerWeek = Math.max(1, Integer.parseInt(maxMatcher.group(1)));
        }

        ObjectNode output = objectMapper.createObjectNode();
        output.put("schemaVersion", "1");

        ArrayNode requirements = output.putArray("requirements");
        ArrayNode fixedAssignments = output.putArray("fixedAssignments");
        output.putArray("doctorConstraints");

        if (targetShift != null && !roomIds.isEmpty() && !doctorIds.isEmpty()) {
            for (LocalDate date : dates) {
                ObjectNode req = requirements.addObject();
                req.put("date", date.toString());
                req.put("shiftPeriodId", targetShift);
                req.put("doctorCount", 1);
                ArrayNode rArr = req.putArray("roomIds");
                rArr.add(targetRoom != null ? targetRoom : roomIds.get(0));
                ArrayNode dArr = req.putArray("eligibleDoctorIds");
                for (String dId : doctorIds) {
                    dArr.add(dId);
                }

                if (targetDoctor != null && targetRoom != null && text.contains(targetDoctor)) {
                    ObjectNode fixed = fixedAssignments.addObject();
                    fixed.put("date", date.toString());
                    fixed.put("doctorId", targetDoctor);
                    fixed.put("shiftPeriodId", targetShift);
                    fixed.put("roomId", targetRoom);
                }
            }
        }

        ObjectNode defaults = output.putObject("generationDefaults");
        defaults.put("maxShiftsPerWeek", maxPerWeek);
        defaults.put("maxShiftsPerDay", 1);
        defaults.put("maxConsecutiveDays", 5);
        defaults.put("slotDurationMinutes", 15);
        defaults.put("capacityPerSlot", 1);
        defaults.put("balance", true);

        return new AiStructuredResponse(request.requestId(), "stub-v1", "schedule-v1", output);
    }

    private static List<String> extractIds(List<Map<String, Object>> list, String key) {
        if (list == null) {
            return List.of();
        }
        List<String> ids = new ArrayList<>();
        for (Map<String, Object> item : list) {
            Object v = item.get(key);
            if (v != null) {
                ids.add(String.valueOf(v));
            }
        }
        return ids;
    }

    private static String firstMatch(Pattern pattern, String text, String fallback) {
        Matcher m = pattern.matcher(text);
        return m.find() ? m.group(1) : fallback;
    }

    private static String resolveShift(String text, List<Map<String, Object>> shifts, List<String> shiftIds) {
        Matcher m = SHIFT_TOKEN.matcher(text);
        if (m.find()) {
            return m.group(1);
        }
        for (Map<String, Object> shift : shifts) {
            Object name = shift.get("name");
            Object id = shift.get("shiftPeriodId");
            if (name != null && id != null && text.contains(String.valueOf(name))) {
                return String.valueOf(id);
            }
        }
        return shiftIds.isEmpty() ? null : shiftIds.get(0);
    }
}
