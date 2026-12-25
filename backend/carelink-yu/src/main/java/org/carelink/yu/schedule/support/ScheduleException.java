package org.carelink.yu.schedule.support;

/**
 * 排班模块业务异常：由 ScheduleExceptionHandler 转为组长 Result 外层（HTTP 状态与 44xxx 业务码分离）。
 * 例：throw new ScheduleException(ScheduleErrorCode.SCHEDULE_CONFLICT, "医生时间重叠", conflictData);
 */
public class ScheduleException extends RuntimeException {

    private final int httpStatus;
    private final int code;
    private final Object data;

    public ScheduleException(ScheduleErrorCode error) {
        this(error, error.message(), null);
    }

    public ScheduleException(ScheduleErrorCode error, String message) {
        this(error, message, null);
    }

    public ScheduleException(ScheduleErrorCode error, String message, Object data) {
        super(message == null || message.isBlank() ? error.message() : message);
        this.httpStatus = error.httpStatus();
        this.code = error.code();
        this.data = data;
    }

    public int getHttpStatus() { return httpStatus; }

    public int getCode() { return code; }

    public Object getData() { return data; }
}
