package com.iaa.config;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import static com.iaa.config.FineractProperties.positiveMillis;

@Getter
@RequiredArgsConstructor
public final class FineractHttpProperties {
    @NotNull
    private final Duration connectTimeout;

    @NotNull
    private final Duration readTimeout;

    @NotNull
    private final Duration acquisitionTimeout;

    @Min(1)
    private final int maxConnections;

    @Min(1)
    private final int maxConnectionsPerRoute;

    @AssertTrue(message = "requires positive timeouts and per-route connections within the pool size")
    public boolean isValid() {
        return positiveMillis(connectTimeout) && positiveMillis(readTimeout) && positiveMillis(acquisitionTimeout)
                && maxConnectionsPerRoute <= maxConnections;
    }
}
