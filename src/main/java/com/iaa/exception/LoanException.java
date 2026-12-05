package com.iaa.exception;

import com.iaa.dto.FieldError;
import java.util.List;
import lombok.Getter;

@Getter
public class LoanException extends RuntimeException {
    private final ErrorCode code;
    private final List<FieldError> errors;

    public LoanException(ErrorCode code) {
        this(code, List.of());
    }

    public LoanException(ErrorCode code, String field, String message) {
        this(code, List.of(new FieldError(field, message)));
    }

    private LoanException(ErrorCode code, List<FieldError> errors) {
        super(code.getMessage());
        this.code = code;
        this.errors = errors;
    }
}
