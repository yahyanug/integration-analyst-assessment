package com.iaa.exception;

import com.iaa.controller.LoanController;
import com.iaa.dto.response.ErrorResponse;
import com.iaa.dto.FieldError;
import com.iaa.filter.CorrelationIdFilter;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import tools.jackson.core.exc.StreamConstraintsException;

@Slf4j
@RestControllerAdvice(assignableTypes = LoanController.class)
public class LoanExceptionHandler {
    private final Counter bodyRejections;
    private final Counter jsonRejections;

    public LoanExceptionHandler(MeterRegistry metrics) {
        bodyRejections = metrics.counter("loan.inbound.payload.rejections", "reason", "body_size");
        jsonRejections = metrics.counter("loan.inbound.payload.rejections", "reason", "json_constraints");
    }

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

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorResponse> malformedRequest(HttpMessageNotReadableException failure) {
        if (failure.contains(BodyLimitExceededException.class)) {
            bodyRejections.increment();
        } else if (failure.contains(StreamConstraintsException.class)) {
            jsonRejections.increment();
        }
        return response(ErrorCode.INVALID_REQUEST, List.of());
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ErrorResponse> unsupportedMediaType() {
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
        return ResponseEntity.status(code.getStatus()).body(new ErrorResponse(code.name(), code.getMessage(),
                MDC.get(CorrelationIdFilter.MDC_KEY), errors));
    }
}
