package com.iaa.config;

import com.iaa.exception.FineractException;
import io.github.resilience4j.common.bulkhead.configuration.BulkheadConfigCustomizer;
import io.github.resilience4j.common.circuitbreaker.configuration.CircuitBreakerConfigCustomizer;
import io.github.resilience4j.common.ratelimiter.configuration.RateLimiterConfigCustomizer;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class FineractResilienceConfiguration {
    public static final String FINERACT = "fineract";

    @Bean
    CircuitBreakerConfigCustomizer fineractCircuitBreakerPolicy() {
        return CircuitBreakerConfigCustomizer.of(FINERACT, builder -> builder.ignoreException(failure ->
                !(failure instanceof FineractException fineract && fineract.isCircuitFailure())));
    }

    @Bean
    BulkheadConfigCustomizer fineractBulkheadPolicy() {
        return BulkheadConfigCustomizer.of(FINERACT, builder -> builder.maxWaitDuration(Duration.ZERO));
    }

    @Bean
    RateLimiterConfigCustomizer fineractRateLimiterPolicy() {
        return RateLimiterConfigCustomizer.of(FINERACT, builder -> builder.timeoutDuration(Duration.ZERO));
    }
}
