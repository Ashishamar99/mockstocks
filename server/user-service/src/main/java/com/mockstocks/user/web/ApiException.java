package com.mockstocks.user.web;

import org.springframework.http.HttpStatus;

/** Thrown for expected failures; turned into an ApiError with this status. */
public class ApiException extends RuntimeException {

    private final HttpStatus status;

    public ApiException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus status() {
        return status;
    }
}
