package com.iaa.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum ErrorCode {
    INVALID_REQUEST(HttpStatus.BAD_REQUEST, "Invalid or missing request parameters"),
    CUSTOMER_NOT_FOUND(HttpStatus.NOT_FOUND, "Customer does not exist"),
    LOAN_PRODUCT_NOT_FOUND(HttpStatus.NOT_FOUND, "Loan product does not exist"),
    CUSTOMER_INACTIVE(HttpStatus.UNPROCESSABLE_CONTENT, "Customer is inactive"),
    LOAN_PRODUCT_UNAVAILABLE(HttpStatus.UNPROCESSABLE_CONTENT, "Loan product is unavailable or unsupported"),
    INVALID_LOAN_AMOUNT(HttpStatus.UNPROCESSABLE_CONTENT, "Loan amount is outside the allowed product limits"),
    INVALID_LOAN_TENOR(HttpStatus.UNPROCESSABLE_CONTENT, "Loan tenor is outside the allowed product limits"),
    LOAN_SCHEDULE_REJECTED(HttpStatus.UNPROCESSABLE_CONTENT, "Loan schedule was rejected by the core banking system"),
    INTERNAL_SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred"),
    CBS_INTEGRATION_ERROR(HttpStatus.BAD_GATEWAY, "Core banking integration failed"),
    CBS_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Core banking system is unavailable"),
    CBS_CIRCUIT_OPEN(HttpStatus.SERVICE_UNAVAILABLE, "Core banking integration is temporarily unavailable"),
    CBS_RATE_LIMITED(HttpStatus.SERVICE_UNAVAILABLE, "Core banking request limit reached"),
    CBS_TIMEOUT(HttpStatus.GATEWAY_TIMEOUT, "Core banking request timed out");

    private final HttpStatus status;
    private final String message;
}
