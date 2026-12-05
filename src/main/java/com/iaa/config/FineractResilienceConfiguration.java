package com.iaa.config;

import com.iaa.exception.FineractException;
import io.github.resilience4j.common.circuitbreaker.configuration.CircuitBreakerConfigCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class FineractResilienceConfiguration {
    public static final String BACKEND = "fineract";

    @Bean
    CircuitBreakerConfigCustomizer fineractCircuitBreakerPolicy() {
        return CircuitBreakerConfigCustomizer.of(BACKEND, builder -> builder.ignoreException(failure ->
                !(failure instanceof FineractException fineract
                        && (fineract.isRetryable() || fineract.getUpstreamStatus() >= 500))));
    }
}
