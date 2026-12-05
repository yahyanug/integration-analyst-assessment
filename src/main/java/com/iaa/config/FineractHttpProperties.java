package com.iaa.config;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import lombok.Getter;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;
import static com.iaa.config.FineractProperties.positiveMillis;

@Getter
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

    @Min(1)
    private final int maxResponseBytes;

    public FineractHttpProperties(Duration connectTimeout, Duration readTimeout, Duration acquisitionTimeout,
                                 int maxConnections, int maxConnectionsPerRoute) {
        this(connectTimeout, readTimeout, acquisitionTimeout, maxConnections, maxConnectionsPerRoute, 1_048_576);
    }

    @ConstructorBinding
    public FineractHttpProperties(Duration connectTimeout, Duration readTimeout, Duration acquisitionTimeout,
                                 int maxConnections, int maxConnectionsPerRoute,
                                 @DefaultValue("1048576") int maxResponseBytes) {
        this.connectTimeout = connectTimeout;
        this.readTimeout = readTimeout;
        this.acquisitionTimeout = acquisitionTimeout;
        this.maxConnections = maxConnections;
        this.maxConnectionsPerRoute = maxConnectionsPerRoute;
        this.maxResponseBytes = maxResponseBytes;
    }

    @AssertTrue(message = "requires positive timeouts and per-route connections within the pool size")
    public boolean isValid() {
        return positiveMillis(connectTimeout) && positiveMillis(readTimeout) && positiveMillis(acquisitionTimeout)
                && maxConnectionsPerRoute <= maxConnections;
    }
}
