package com.iaa.exception;

import com.iaa.config.LoanProperties;
import com.iaa.controller.LoanController;
import com.iaa.dto.response.ErrorResponse;
import com.iaa.dto.FieldError;
import com.iaa.filter.CorrelationIdFilter;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Slf4j
@RestControllerAdvice(assignableTypes = LoanController.class)
@RequiredArgsConstructor
public class LoanExceptionHandler {
    private final LoanProperties properties;

    @ExceptionHandler(LoanException.class)
    ResponseEntity<ErrorResponse> loanFailure(LoanException failure) {
        return response(failure.getCode(), failure.getErrors());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ErrorResponse> constraintFailure(MethodArgumentNotValidException failure) {
        List<FieldError> errors = failure.getBindingResult().getFieldErrors().stream()
                .map(error -> new FieldError(error.getField(), error.getDefaultMessage()))
                .toList();
        return response(ErrorCode.INVALID_REQUEST, errors);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, HttpMediaTypeNotSupportedException.class})
    ResponseEntity<ErrorResponse> malformedRequest() {
        return response(ErrorCode.INVALID_REQUEST, List.of());
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorResponse> unexpectedFailure(Exception failure) {
        log.atError().addKeyValue("exceptionType", failure.getClass().getSimpleName())
                .log("Unexpected loan schedule failure");
        return response(ErrorCode.INTERNAL_SERVER_ERROR, List.of());
    }

    private ResponseEntity<ErrorResponse> response(ErrorCode code, List<FieldError> errors) {
        log.atInfo().addKeyValue("code", code.name()).addKeyValue("status", code.getStatus().value())
                .log("Loan schedule failed");
        boolean rejected = code == ErrorCode.LOAN_SCHEDULE_REJECTED;
        String responseCode = rejected ? properties.getApi().getRejectionCode() : code.name();
        String message = rejected ? properties.getApi().getRejectionMessage() : code.getMessage();
        return ResponseEntity.status(code.getStatus()).body(new ErrorResponse(responseCode, message,
                MDC.get(CorrelationIdFilter.MDC_KEY), errors));
    }
}
