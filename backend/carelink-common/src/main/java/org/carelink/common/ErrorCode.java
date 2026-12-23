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
    INTERNAL(500, "服务处理失败");

    private final int status;
    private final String message;

    ErrorCode(int status, String message) {
        this.status = status;
        this.message = message;
    }
    public int status() { return status; }
    public String message() { return message; }
}
