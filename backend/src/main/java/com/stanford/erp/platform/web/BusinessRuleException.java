package com.stanford.erp.platform.web;

import org.springframework.http.HttpStatus;

/** A rule of the business was violated. Rendered as {"error": "<code>"} with the given status. */
public class BusinessRuleException extends RuntimeException {

    private final HttpStatus status;

    public BusinessRuleException(HttpStatus status, String code) {
        super(code);
        this.status = status;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return getMessage();
    }
}