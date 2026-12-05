package com.iaa.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.time.Duration;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.NestedConfigurationProperty;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("integration.fineract")
@Getter
@RequiredArgsConstructor
public final class FineractProperties {
    @NotNull
    private final URI baseUrl;

    @NotBlank
    private final String username;

    @NotBlank
    private final String password;

    @NotBlank
    private final String tenantId;

    private final boolean allowLoopbackHttp;

    @NotNull
    @Valid
    @NestedConfigurationProperty
    private final FineractHttpProperties http;

    @NotNull
    @Valid
    @NestedConfigurationProperty
    private final FineractRetryProperties retry;

    @NotNull
    @NestedConfigurationProperty
    private final FineractSslProperties ssl;

    @AssertTrue(message = "must use HTTPS or explicitly enabled loopback HTTP, without userinfo, query or fragment")
    public boolean isBaseUrlValid() {
        if (baseUrl == null || baseUrl.getHost() == null || baseUrl.getUserInfo() != null
                || baseUrl.getRawQuery() != null || baseUrl.getRawFragment() != null) {
            return false;
        }
        return "https".equalsIgnoreCase(baseUrl.getScheme()) || (allowLoopbackHttp
                && "http".equalsIgnoreCase(baseUrl.getScheme())
                && ("localhost".equalsIgnoreCase(baseUrl.getHost()) || "127.0.0.1".equals(baseUrl.getHost())));
    }

    @Override
    public String toString() {
        return "FineractProperties";
    }

    static boolean positiveMillis(Duration duration) {
        return duration != null && duration.compareTo(Duration.ofMillis(1)) >= 0
                && duration.compareTo(Duration.ofMillis(Integer.MAX_VALUE)) <= 0;
    }
}
