package com.minibanking.common.exception;

import lombok.Getter;

@Getter
public class BusinessException extends RuntimeException {
    private final String errorCode;
    private final int httpStatus;

    public BusinessException(String errorCode, int httpStatus, String message) {
        super(message);
        this.errorCode = errorCode;
        this.httpStatus = httpStatus;
    }

    public static BusinessException badRequest(String errorCode, String message) {
        return new BusinessException(errorCode, 400, message);
    }

    public static BusinessException unauthorized(String message) {
        return new BusinessException("UNAUTHORIZED", 401, message);
    }

    public static BusinessException forbidden(String message) {
        return new BusinessException("FORBIDDEN", 403, message);
    }

    public static BusinessException notFound(String message) {
        return new BusinessException("RESOURCE_NOT_FOUND", 404, message);
    }

    public static BusinessException conflict(String errorCode, String message) {
        return new BusinessException(errorCode, 409, message);
    }
}
