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
public final class FineractRetryProperties {
    @Min(1)
    private final int maxAttempts;

    @NotNull
    private final Duration initialDelay;

    @NotNull
    private final Duration maxDelay;

    private final double jitter;

    @AssertTrue(message = "requires positive delays, initial delay within max delay, and jitter between 0 and 1")
    public boolean isValid() {
        return positiveMillis(initialDelay) && positiveMillis(maxDelay) && initialDelay.compareTo(maxDelay) <= 0
                && jitter >= 0 && jitter < 1;
    }
}
