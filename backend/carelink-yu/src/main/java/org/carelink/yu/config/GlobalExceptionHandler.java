package org.carelink.yu.config;

import org.carelink.common.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.HttpRequestMethodNotSupportedException;

@RestControllerAdvice
public class GlobalExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private ResponseEntity<Result<Void>> error(ErrorCode code) {
        return ResponseEntity.status(code.status()).body(Result.error(code, MDC.get("traceId")));
    }

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<Result<Void>> business(BusinessException e) {
        return ResponseEntity.status(e.code().status())
                .body(Result.error(e.code(), e.getMessage(), MDC.get("traceId")));
    }

    @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
    ResponseEntity<Result<Void>> tooLarge() { return error(ErrorCode.COMMON_TOO_LARGE); }

    @ExceptionHandler({MethodArgumentNotValidException.class, MethodArgumentTypeMismatchException.class,
            org.springframework.web.multipart.support.MissingServletRequestPartException.class,
            org.springframework.web.bind.MissingRequestHeaderException.class,
            HttpMessageNotReadableException.class, org.springframework.web.bind.MissingServletRequestParameterException.class})
    ResponseEntity<Result<Void>> invalid() { return error(ErrorCode.INVALID); }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<Result<Void>> denied() { return error(ErrorCode.FORBIDDEN); }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<Result<Void>> absent() { return error(ErrorCode.NOT_FOUND); }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<Result<Void>> method() { return error(ErrorCode.METHOD); }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Result<Void>> unexpected(Exception e) {
        log.error("Request failed: {}", e.getClass().getSimpleName());
        return error(ErrorCode.INTERNAL);
    }
}
