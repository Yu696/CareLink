package com.carelink.li.common;

/**
 * 通用错误码。联合设计只明确了余组 41xxx~45xxx、公共 AI 46xxx、沈组 50xxx，
 * 尚未约定李组业务码段，因此当前沿用「业务 code 直接使用 HTTP 值」的通用约定，
 * 不私自占用 47xxx 等码段。等组长明确码段后再替换 business code。
 */
public enum ErrorCode {
    INVALID(400, 400, "请求参数有误"),
    UNAUTHORIZED(401, 401, "请重新登录"),
    FORBIDDEN(403, 403, "无权执行此操作"),
    NOT_FOUND(404, 404, "未找到请求的资源"),
    METHOD_NOT_ALLOWED(405, 405, "请求方法不支持"),
    CONFLICT(409, 409, "状态冲突"),
    UNSUPPORTED_MEDIA_TYPE(415, 415, "请求内容类型不支持"),
    UNPROCESSABLE(422, 422, "业务条件不满足"),
    UNAVAILABLE(503, 503, "服务暂时不可用"),
    INTERNAL(500, 500, "服务处理失败");

    private final int httpStatus;
    private final int code;
    private final String message;

    ErrorCode(int httpStatus, int code, String message) {
        this.httpStatus = httpStatus;
        this.code = code;
        this.message = message;
    }

    /** HTTP 状态码。 */
    public int httpStatus() {
        return httpStatus;
    }

    /** 响应体中的业务 code。 */
    public int code() {
        return code;
    }

    /** 可直接展示给调用方的默认说明。 */
    public String message() {
        return message;
    }
}
