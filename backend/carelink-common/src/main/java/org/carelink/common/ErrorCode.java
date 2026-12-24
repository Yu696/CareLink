package org.carelink.common;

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
    PAY_IDEMPOTENCY_CONFLICT(409, 409, "幂等键或业务键复用但内容不同");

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
