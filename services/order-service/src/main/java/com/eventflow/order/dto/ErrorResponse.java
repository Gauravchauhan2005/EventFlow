package com.eventflow.order.dto;

import java.time.Instant;
import java.util.Map;

public record ErrorResponse(
        Instant timestamp,
        int status,
        String errorCode,
        String message,
        String path,
        String correlationId,
        Map<String, String> fieldErrors
) {
    public static ErrorResponse of(
            int status,
            String errorCode,
            String message,
            String path,
            String correlationId
    ) {
        return new ErrorResponse(Instant.now(), status, errorCode, message, path, correlationId, Map.of());
    }
}
