package com.iaa.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

import com.iaa.dto.FieldError;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@JsonInclude(JsonInclude.Include.NON_EMPTY)
@Data
@AllArgsConstructor
@NoArgsConstructor
public class ErrorResponse {
    private String code;
    private String message;
    private String correlationId;
    private List<FieldError> errors;
}
