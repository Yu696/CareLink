package org.carelink.yu.schedule;

import org.carelink.common.Result;
import org.carelink.yu.schedule.support.AbstractDbIntegrationTest;
import org.carelink.yu.schedule.support.ScheduleErrorCode;
import org.carelink.yu.schedule.support.ScheduleException;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 验证排班模块自有 ScheduleExceptionHandler 输出组长 Result 外层（HTTP 状态与 44xxx 业务码分离、data 保留）。 */
@Import(ScheduleExceptionProbeTest.ProbeController.class)
class ScheduleExceptionProbeTest extends AbstractDbIntegrationTest {

    @RestController
    static class ProbeController {
        @GetMapping("/api/v1/schedule-test/conflict")
        public Result<Void> conflict() {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_CONFLICT, "医生时间重叠",
                    Map.of("scheduleId", "4101"));
        }
    }

    @Test
    void scheduleExceptionMapsToHttpStatusAndBusinessCode() throws Exception {
        mockMvc.perform(get("/api/v1/schedule-test/conflict").with(asAdmin()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value(44008))
                .andExpect(jsonPath("$.message").value("医生时间重叠"))
                .andExpect(jsonPath("$.data.scheduleId").value("4101"))
                .andExpect(jsonPath("$.traceId").exists())
                .andExpect(jsonPath("$.timestamp").exists());
    }
}
