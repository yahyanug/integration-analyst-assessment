package com.iaa.config;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public final class LoanApiProperties {
    @NotBlank
    private final String successMessage;

    @NotBlank
    private final String rejectionCode;

    @NotBlank
    private final String rejectionMessage;
}
