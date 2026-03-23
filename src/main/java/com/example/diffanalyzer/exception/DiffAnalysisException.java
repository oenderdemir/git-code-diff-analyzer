package com.example.diffanalyzer.exception;

import org.springframework.http.HttpStatus;

/**
 * Domain-specific exception for diff analysis failures.
 */
public class DiffAnalysisException extends RuntimeException {

    private final HttpStatus status;

    public DiffAnalysisException(String message) {
        this(message, HttpStatus.BAD_REQUEST);
    }

    public DiffAnalysisException(String message, Throwable cause) {
        this(message, HttpStatus.INTERNAL_SERVER_ERROR, cause);
    }

    public DiffAnalysisException(String message, HttpStatus status) {
        super(message);
        this.status = status;
    }

    public DiffAnalysisException(String message, HttpStatus status, Throwable cause) {
        super(message, cause);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
