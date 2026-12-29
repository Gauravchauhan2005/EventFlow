package com.eventflow.order.exception;

import org.springframework.http.HttpStatus;

public class IdempotencyKeyConflictException extends ApiException {
    public IdempotencyKeyConflictException(HttpStatus status, String errorCode, String message) {
        super(status, errorCode, message);
    }
}
