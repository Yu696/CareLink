package com.carelink.li.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 统一错误响应：HTTP 状态表达传输结果，响应体 code/message 表达业务结果。
 * 不向调用方暴露堆栈、SQL、表结构或患者敏感原文。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private ResponseEntity<Result<Void>> respond(ErrorCode errorCode) {
        return respond(errorCode, errorCode.message());
    }

    private ResponseEntity<Result<Void>> respond(ErrorCode errorCode, String message) {
        return ResponseEntity.status(errorCode.httpStatus()).body(Result.error(errorCode.code(), message));
    }

    @ExceptionHandler(BizException.class)
    ResponseEntity<Result<Void>> business(BizException e) {
        return respond(e.errorCode(), e.getMessage());
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, MethodArgumentTypeMismatchException.class,
            HttpMessageNotReadableException.class, MissingServletRequestParameterException.class})
    ResponseEntity<Result<Void>> invalid() {
        return respond(ErrorCode.INVALID);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<Result<Void>> absent() {
        return respond(ErrorCode.NOT_FOUND);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<Result<Void>> methodNotAllowed() {
        return respond(ErrorCode.METHOD_NOT_ALLOWED);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<Result<Void>> mediaType() {
        return respond(ErrorCode.UNSUPPORTED_MEDIA_TYPE);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<Result<Void>> uploadTooLarge() {
        return respond(ErrorCode.INVALID, "Excel 文件不能超过 5MB");
    }

    @ExceptionHandler(MultipartException.class)
    ResponseEntity<Result<Void>> multipartInvalid() {
        return respond(ErrorCode.INVALID, "上传请求无效，请重新选择 Excel 文件");
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<Result<Void>> dataAccess(DataAccessException e) {
        log.error("Data access failed traceId={} type={}", Trace.current(), e.getClass().getSimpleName());
        return respond(ErrorCode.UNAVAILABLE);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Result<Void>> unexpected(Exception e) {
        log.error("Request failed traceId={} type={}", Trace.current(), e.getClass().getSimpleName());
        return respond(ErrorCode.INTERNAL);
    }
}
