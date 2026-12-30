package org.carelink.common;

/**
 * 统一错误码。status 为 HTTP 状态，code 为响应体业务码；未细分业务码的通用错误 code 取 HTTP 值。
 */
public enum ErrorCode {
    INVALID(400, "请求参数有误"),
    LOGIN_FAILED(401, "账号或密码错误"),
    UNAUTHORIZED(401, "请重新登录"),
    FORBIDDEN(403, "无权执行此操作"),
    NOT_FOUND(404, "未找到请求的资源"),
    METHOD(405, "请求方法不支持"),
    TAKEN(409, "用户名已被占用"),
    PASSWORD(422, "原密码不正确或新旧密码相同"),
    UNAVAILABLE(503, "服务暂时不可用"),
    INTERNAL(500, "服务处理失败"),
    AI_UNAVAILABLE(503, 41008, "智能服务暂不可用，请联系人工导诊"),
    TRIAGE_CHANGED(409, 41015, "输入已变化，请刷新后重试"),
    TRIAGE_STOP(422, 41017, "常规导诊已停止，请联系人工导诊"),

    // 公共 AI 业务码 46xxx（docs/三组联合设计/03_服务间公共接口.md：公共 AI 预留 46xxx）
    AI_OUTPUT_INVALID(422, 46001, "智能输出不符合结构，请重试或转人工"),

    // 公共模块业务码 45xxx（docs/三组联合设计/05_余组公共模块.md），HTTP 状态与响应 code 分开。
    COMMON_INVALID(400, 45001, "参数有误"),
    COMMON_UNAUTHORIZED(401, 45002, "凭证无效"),
    COMMON_FORBIDDEN(403, 45003, "权限不足"),
    COMMON_NOT_FOUND(404, 45004, "资源不存在"),
    COMMON_CONFLICT(409, 45005, "唯一键或状态冲突"),
    COMMON_UNPROCESSABLE(422, 45006, "业务条件不满足"),
    COMMON_TOO_LARGE(413, 45007, "文件过大"),

    // 缴费模块业务码 43xxx（docs/三组联合设计/04 §9、docs/yu/线上缴费服务）。
    PAY_NOT_FOUND(404, 43003, "缴费单不存在"),
    PAY_STATE_CONFLICT(409, 43005, "缴费单已关闭或已退款，不能执行该操作"),
    PAY_AMOUNT_MISMATCH(422, 43007, "金额不符"),
    PAY_MOCK_DISABLED(403, 43012, "模拟支付关闭"),
    PAY_IDEMPOTENCY_CONFLICT(409, 409, "幂等键或业务键复用但内容不同"),

    // 预约挂号 42xxx
    REG_INVALID(400, 42001, "参数缺失、格式错误或时间范围不合法"),
    REG_IDEMPOTENCY_CONFLICT(409, 42009, "相同幂等键对应不同请求内容"),
    SCHEDULE_NOT_FOUND(404, 42201, "排班不存在"),
    SCHEDULE_STATE_CONFLICT(409, 42202, "排班状态不允许该操作"),
    NO_QUOTA(409, 42301, "号源不足"),
    ORDER_NOT_FOUND(404, 42302, "挂号单不存在"),
    ORDER_STATE_CONFLICT(409, 42303, "挂号单状态不允许该操作"),
    DUPLICATE_APPOINTMENT(409, 42304, "同一就诊人该时段已有有效挂号单"),
    SCHEDULE_NOT_BOOKABLE(409, 42305, "排班已停诊或未发布，无法预约"),
    PATIENT_NOT_RELATED(403, 42306, "就诊人不存在或不属于当前用户"),
    TRIAGE_SOURCE_INVALID(422, 42307, "导诊推荐无效"),
    WAITLIST_DUPLICATE(409, 42401, "已存在排队中的候补或加号申请"),
    WAITLIST_NOT_FOUND(404, 42402, "候补记录不存在"),
    WAITLIST_STATE_CONFLICT(409, 42403, "候补状态不允许该操作"),
    WAITLIST_EXPIRED(409, 42404, "候补通知已过期"),
    WAITLIST_AUDITED(409, 42405, "加号申请已审批"),
    PAYMENT_FAILED(503, 42502, "缴费服务调用失败"),
    DEPENDENCY_UNAVAILABLE(503, 42504, "必要依赖服务不可用");

    private final int status;
    private final int code;
    private final String message;

    ErrorCode(int status, String message) {
        this(status, status, message);
    }

    ErrorCode(int status, int code, String message) {
        this.status = status;
        this.code = code;
        this.message = message;
    }

    /** HTTP 状态码。 */
    public int status() { return status; }

    /** 响应体中的业务 code。 */
    public int code() { return code; }

    public String message() { return message; }
}
