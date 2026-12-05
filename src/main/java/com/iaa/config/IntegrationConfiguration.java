package com.iaa.config;

import com.iaa.feign.FineractHttpTransport;
import feign.Client;
import java.io.InputStream;
import java.security.KeyStore;
import javax.net.ssl.SSLContext;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.ssl.ClientTlsStrategyBuilder;
import org.apache.hc.core5.ssl.SSLContexts;
import org.apache.hc.core5.util.TimeValue;
import org.apache.hc.core5.util.Timeout;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({FineractProperties.class, LoanProperties.class})
public class IntegrationConfiguration {

    @Bean
    CloseableHttpClient fineractHttpClient(FineractProperties properties) throws Exception {
        FineractHttpProperties http = properties.getHttp();
        PoolingHttpClientConnectionManager connections = PoolingHttpClientConnectionManagerBuilder.create()
                .setTlsSocketStrategy(ClientTlsStrategyBuilder.create().setSslContext(sslContext(properties.getSsl())).buildClassic())
                .setMaxConnTotal(http.getMaxConnections())
                .setMaxConnPerRoute(http.getMaxConnectionsPerRoute())
                .setDefaultConnectionConfig(ConnectionConfig.custom()
                        .setConnectTimeout(Timeout.of(http.getConnectTimeout()))
                        .setSocketTimeout(Timeout.of(http.getReadTimeout()))
                        .setValidateAfterInactivity(TimeValue.ofSeconds(2))
                        .build())
                .build();

        HttpClientBuilder builder = HttpClients.custom()
                .setConnectionManager(connections)
                .setDefaultRequestConfig(RequestConfig.custom()
                        .setConnectionRequestTimeout(Timeout.of(http.getAcquisitionTimeout()))
                        .setAuthenticationEnabled(false)
                        .setRedirectsEnabled(false)
                        .build())
                .disableAutomaticRetries()
                .disableRedirectHandling()
                .disableCookieManagement()
                .evictExpiredConnections()
                .evictIdleConnections(TimeValue.ofSeconds(30));
        return FineractHttpTransport.limitResponseBodies(builder, http.getMaxResponseBytes()).build();
    }

    @Bean
    Client fineractFeignTransport(CloseableHttpClient fineractHttpClient) {
        return new FineractHttpTransport(fineractHttpClient);
    }

    private SSLContext sslContext(FineractSslProperties ssl) throws Exception {
        if (ssl.getTrustStore() == null) {
            return SSLContexts.createSystemDefault();
        }
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream input = ssl.getTrustStore().getInputStream()) {
            String password = ssl.getTrustStorePassword();
            store.load(input, password == null ? null : password.toCharArray());
        }
        return SSLContexts.custom().loadTrustMaterial(store, null).build();
    }
}
