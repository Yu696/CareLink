package org.carelink.yu.schedule.support;

/**
 * 排班模块自有错误码（不修改组长公共 ErrorCode）。
 * status 为 HTTP 状态，code 为响应体业务码：通用错误 code=HTTP 状态值；
 * 排班业务码占 44xxx 段（见 docs/三组联合设计/04_余组挂号排班导诊与缴费.md 第 9 节）。
 */
public enum ScheduleErrorCode {
    BAD_REQUEST(400, 400, "请求参数有误"),
    UNAUTHORIZED(401, 401, "请重新登录"),
    FORBIDDEN(403, 403, "无权执行此操作"),
    NOT_FOUND(404, 404, "未找到请求的资源"),
    CONFLICT(409, 409, "请求冲突或数据已变更"),
    UNPROCESSABLE(422, 422, "业务条件不满足"),
    SERVICE_UNAVAILABLE(503, 503, "必要依赖不可用"),
    GATEWAY_TIMEOUT(504, 504, "必要依赖超时"),

    SCHEDULE_DUPLICATE(409, 44004, "同周同科室已存在周计划或唯一键冲突"),
    SCHEDULE_PLAN_STATUS(409, 44005, "周计划状态不允许当前操作"),
    SCHEDULE_CONFLICT(422, 44008, "排班冲突：医生/诊室时间重叠、超出周计划日期或号别不可用"),
    SCHEDULE_IMPORT_INVALID(422, 44009, "导入校验失败，不能提交"),
    SCHEDULE_AI_UNAVAILABLE(503, 44101, "公共 AI 不可用，规则解析失败");

    // 04 文档未单列业务码的场景一律使用上面的通用错误码（code = HTTP 状态值）：
    // - 同一周计划已有生成任务在运行 → CONFLICT (409/409)
    // - 规则未解析、未启用或与周计划不匹配 → UNPROCESSABLE (422/422)
    // - 公共 AI 超时 → GATEWAY_TIMEOUT (504/504)

    private final int httpStatus;
    private final int code;
    private final String message;

    ScheduleErrorCode(int httpStatus, int code, String message) {
        this.httpStatus = httpStatus;
        this.code = code;
        this.message = message;
    }

    public int httpStatus() { return httpStatus; }

    public int code() { return code; }

    public String message() { return message; }
}
