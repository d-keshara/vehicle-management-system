package com.lankaautocare.api.config;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

// Optimistic locking (@Version on stock-holding entities) makes the second of
// two simultaneous updates fail instead of silently overwriting the first.
// This turns that failure into a clear 409 the UI can show, wherever it surfaces.
@RestControllerAdvice
public class ApiExceptionHandler {

    public static final String CONCURRENT_UPDATE =
            "Someone else changed this stock at the same moment. Nothing was saved — please refresh and try again.";

    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    public ResponseEntity<String> handleConcurrentUpdate(ObjectOptimisticLockingFailureException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(CONCURRENT_UPDATE);
    }

    // For controllers that catch RuntimeException themselves: keep the friendly
    // conflict message instead of Hibernate's internal one.
    public static ResponseEntity<?> toResponse(RuntimeException e) {
        if (e instanceof ObjectOptimisticLockingFailureException) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(CONCURRENT_UPDATE);
        }
        return ResponseEntity.badRequest().body(e.getMessage());
    }
}
