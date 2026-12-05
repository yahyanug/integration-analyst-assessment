package com.iaa.feign;

import com.iaa.config.FineractProperties;
import com.iaa.filter.CorrelationIdFilter;
import feign.Logger;
import feign.RequestInterceptor;
import feign.Retryer;
import feign.auth.BasicAuthRequestInterceptor;
import feign.codec.ErrorDecoder;
import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

public class FineractFeignConfiguration {
    @Bean
    Retryer fineractRetryer() {
        return Retryer.NEVER_RETRY;
    }

    @Bean
    Logger.Level fineractLoggingLevel() {
        return Logger.Level.NONE;
    }

    @Bean
    ErrorDecoder fineractErrorDecoder(ObjectMapper mapper) {
        return new FineractErrorDecoder(mapper);
    }

    @Bean
    RequestInterceptor fineractHeaders(FineractProperties properties) {
        BasicAuthRequestInterceptor authentication =
                new BasicAuthRequestInterceptor(properties.getUsername(), properties.getPassword());
        return template -> {
            authentication.apply(template);
            template.header("Fineract-Platform-TenantId", properties.getTenantId());
            template.header("Accept", "application/json");
            String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
            if (correlationId != null) {
                template.header(CorrelationIdFilter.HEADER, correlationId);
            }
        };
    }
}
