package com.snykrewrite.dashboard.shared.error;

/** Raised when a request is well-formed but violates a business rule (HTTP 422). */
public class DomainRuleViolationException extends RuntimeException {

    public DomainRuleViolationException(String message) {
        super(message);
    }
}
