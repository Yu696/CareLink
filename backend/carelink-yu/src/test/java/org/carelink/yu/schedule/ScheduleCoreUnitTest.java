package org.carelink.yu.schedule;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.carelink.yu.schedule.port.ScheduleAiPort;
import org.carelink.yu.schedule.port.StubScheduleAiPort;
import org.carelink.yu.schedule.service.ScheduleGenerationService;
import org.carelink.yu.schedule.service.ScheduleImportService;
import org.carelink.yu.schedule.service.ScheduleRuleService;
import org.carelink.yu.schedule.support.SpreadsheetCodec;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 无外部依赖的核心逻辑单元测试（无需 Docker/MySQL，本机可直接运行）：
 * 覆盖 XLSX 模板生成与解析、UTF-8 CSV 解析、AI 脱敏替换、连续出诊天数校验与 AI 默认桩。
 */
class ScheduleCoreUnitTest {

    @Test
    void xlsxTemplateRoundTripMatchesFixedHeaders() {
        byte[] xlsx = SpreadsheetCodec.generateTemplateXlsx(ScheduleImportService.TEMPLATE_HEADERS);
        assertThat(xlsx).isNotEmpty();

        List<List<String>> rows = SpreadsheetCodec.parseXlsx(xlsx);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).containsExactlyElementsOf(ScheduleImportService.TEMPLATE_HEADERS);
    }

    @Test
    void csvParserHandlesUtf8BomQuotesAndBlankLines() {
        String csv = "\uFEFF医生工号,出诊日期,班次编码,诊室编码,号别编码,时段时长,每时段容量,备注\r\n"
                + "DEMO-D001,2027-01-12,AM,M101,NORMAL,15,1,\"含逗号,备注\"\r\n"
                + "\r\n"
                + "DEMO-D001,2027-01-13,PM,M101,EXPERT,,,\n";
        List<List<String>> rows = SpreadsheetCodec.parseCsv(csv.getBytes(StandardCharsets.UTF_8));
        assertThat(rows).hasSize(3);
        assertThat(rows.get(1).get(0)).isEqualTo("DEMO-D001");
        assertThat(rows.get(1).get(7)).isEqualTo("含逗号,备注");
        assertThat(rows.get(2).get(4)).isEqualTo("EXPERT");
    }

    @Test
    void sanitizeTextReplacesLongestTokensFirstWithoutLeakingNames() {
        String raw = "普通内科张伟明主任与张伟于周一上午在内科一诊室出诊";
        String sanitized = ScheduleRuleService.sanitizeText(raw, List.of(
                Map.entry("张伟", "D2"),
                Map.entry("张伟明", "D1"),
                Map.entry("普通内科", "K1"),
                Map.entry("内科一诊室", "R1")
        ));
        assertThat(sanitized).isEqualTo("K1D1主任与D2于周一上午在R1出诊");
        assertThat(sanitized).doesNotContain("张伟").doesNotContain("普通内科").doesNotContain("内科一诊室");
    }

    @Test
    void consecutiveDaysCheckRespectsMaxStreak() {
        Set<LocalDate> existing = Set.of(
                LocalDate.of(2027, 1, 11),
                LocalDate.of(2027, 1, 12),
                LocalDate.of(2027, 1, 13)
        );
        assertThat(ScheduleGenerationService.wouldExceedConsecutiveDays(existing, LocalDate.of(2027, 1, 14), 4))
                .isFalse();
        assertThat(ScheduleGenerationService.wouldExceedConsecutiveDays(existing, LocalDate.of(2027, 1, 14), 3))
                .isTrue();
        assertThat(ScheduleGenerationService.wouldExceedConsecutiveDays(existing, LocalDate.of(2027, 1, 15), 3))
                .isFalse();
    }

    @Test
    void stubAiPortProducesValidSchemaV1Output() {
        StubScheduleAiPort stub = new StubScheduleAiPort(new ObjectMapper());
        Map<String, Object> input = Map.of(
                "contentText", "D1 于周一上午在 R1 出诊，每人本周最多 4 班。",
                "weekCode", "2027-W02",
                "weekStartDate", "2027-01-11",
                "weekEndDate", "2027-01-17",
                "departmentId", "K1",
                "doctors", List.of(Map.of("doctorId", "D1")),
                "shiftPeriods", List.of(Map.of("shiftPeriodId", "B1", "name", "上午", "startTime", "08:00", "endTime", "12:00", "crossDay", false)),
                "rooms", List.of(Map.of("roomId", "R1"))
        );
        ScheduleAiPort.AiStructuredResponse resp = stub.structured(
                new ScheduleAiPort.AiStructuredRequest("sch-test-1", "SCHEDULE_RULE_PARSE", "1", input));

        assertThat(resp.output().path("schemaVersion").asText()).isEqualTo("1");
        assertThat(resp.output().path("fixedAssignments")).hasSize(1);
        assertThat(resp.output().path("fixedAssignments").get(0).path("date").asText()).isEqualTo("2027-01-11");
        assertThat(resp.output().path("generationDefaults").path("maxShiftsPerWeek").asInt()).isEqualTo(4);
    }
}
