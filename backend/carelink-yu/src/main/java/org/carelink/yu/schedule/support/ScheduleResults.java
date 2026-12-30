package org.carelink.yu.schedule.support;

import org.carelink.common.Result;
import org.slf4j.MDC;

import java.time.Instant;

/**
 * 排班接口响应辅助（复用组长 Result record，不修改公共模块）。
 */
public final class ScheduleResults {

    private ScheduleResults() {
    }

    /** S021 等异步受理：HTTP 202 + code 202。 */
    public static <T> Result<T> accepted(T data) {
        return new Result<>(202, "已受理", data, MDC.get("traceId"), Instant.now());
    }
}
