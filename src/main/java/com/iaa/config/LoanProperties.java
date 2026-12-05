package com.iaa.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.NestedConfigurationProperty;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("loan")
@Getter
@RequiredArgsConstructor
public final class LoanProperties {
    @NotNull
    private final Duration requestDeadline;

    @NotNull
    @Valid
    @NestedConfigurationProperty
    private final LoanApiProperties api;

    @AssertTrue(message = "request deadline must be between 1 ms and 1 hour")
    public boolean isDeadlineValid() {
        return requestDeadline != null && requestDeadline.compareTo(Duration.ofMillis(1)) >= 0
                && requestDeadline.compareTo(Duration.ofHours(1)) <= 0;
    }

}
