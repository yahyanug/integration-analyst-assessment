package com.iaa.config;

import jakarta.validation.constraints.Min;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("loan.inbound")
@Getter
@RequiredArgsConstructor
public final class LoanInboundProperties {
    @Min(1)
    private final long maxBodyBytes;

    @Min(1)
    private final int maxConcurrentRequests;
}
