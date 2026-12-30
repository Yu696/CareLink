package org.carelink.common;

public class BusinessException extends RuntimeException {
    private final ErrorCode code;

    public BusinessException(ErrorCode code) {
        super(code.message());
        this.code = code;
    }

    /** 需要向前端透传更具体说明时使用，例如导诊失效原因或号源不足提示。 */
    public BusinessException(ErrorCode code, String message) {
        super(message == null || message.isBlank() ? code.message() : message);
        this.code = code;
    }

    public ErrorCode code() { return code; }
}
