package com.aibuddy.lms.identity;

import org.springframework.http.HttpStatus;

final class IdentityProblem extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    IdentityProblem(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    HttpStatus status() {
        return status;
    }

    String code() {
        return code;
    }
}
