package com.iaa.config;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;

@Getter
@RequiredArgsConstructor
public final class FineractSslProperties {
    private final Resource trustStore;
    private final String trustStorePassword;

    @Override
    public String toString() {
        return "FineractSslProperties";
    }
}
