package com.iaa.config;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import feign.Client;
import feign.Request;
import feign.Response;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLException;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.core5.http.ConnectionRequestTimeoutException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.FileSystemResource;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FineractHttpClientTest {
    private final IntegrationConfiguration config = new IntegrationConfiguration();
    private final Request.Options timeouts = new Request.Options(1, TimeUnit.SECONDS, 2, TimeUnit.SECONDS, false);

    @Test
    void leasedConnectionEnforcesAcquisitionTimeout() throws Exception {
        WireMockServer stub = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        stub.start();
        try {
            stub.stubFor(get(urlEqualTo("/client")).willReturn(okJson("{\"id\":1}")));
            try (CloseableHttpClient pooled = config.fineractHttpClient(properties(stub.baseUrl(), null))) {
                Client transport = config.fineractFeignTransport(pooled);
                try (Response first = transport.execute(request(stub.baseUrl()), timeouts)) {
                    assertThat(first.status()).isEqualTo(200);
                    assertThatThrownBy(() -> {
                        try (Response unexpected = transport.execute(request(stub.baseUrl()), timeouts)) {
                            throw new AssertionError("Pool granted a second connection, status " + unexpected.status());
                        }
                    }).isInstanceOf(ConnectionRequestTimeoutException.class);
                }
                try (Response next = transport.execute(request(stub.baseUrl()), timeouts)) {
                    assertThat(next.status()).isEqualTo(200);
                }
            }
        } finally {
            stub.stop();
        }
    }

    @Test
    void dedicatedTruststoreStillRequiresMatchingHostname(@TempDir Path temporary) throws Exception {
        Path serverKeys = temporary.resolve("stub.p12");
        Path certificate = temporary.resolve("stub-cert.pem");
        Path truststore = temporary.resolve("trust.p12");
        keytool(List.of("-genkeypair", "-keystore", serverKeys.toString(), "-storetype", "PKCS12",
                "-alias", "stub", "-keyalg", "RSA", "-keysize", "2048", "-validity", "7", "-dname", "CN=localhost",
                "-ext", "SAN=dns:localhost", "-storepass", "test-only"));
        keytool(List.of("-exportcert", "-rfc", "-keystore", serverKeys.toString(), "-alias", "stub",
                "-file", certificate.toString(), "-storepass", "test-only"));
        keytool(List.of("-importcert", "-noprompt", "-keystore", truststore.toString(), "-storetype", "PKCS12",
                "-alias", "stub", "-file", certificate.toString(), "-storepass", "test-only"));

        WireMockServer stub = new WireMockServer(WireMockConfiguration.options().dynamicPort().dynamicHttpsPort()
                .keystoreType("PKCS12").keystorePath(serverKeys.toString()).keystorePassword("test-only").keyManagerPassword("test-only"));
        stub.start();
        try {
            stub.stubFor(get(urlEqualTo("/client")).willReturn(okJson("{\"id\":1}")));
            String url = "https://localhost:" + stub.httpsPort();
            try (CloseableHttpClient pooled = config.fineractHttpClient(properties(url, truststore))) {
                Client transport = config.fineractFeignTransport(pooled);
                try (Response trusted = transport.execute(request(url), timeouts)) {
                    assertThat(trusted.status()).isEqualTo(200);
                }
                assertThatThrownBy(() -> transport.execute(request(url.replace("localhost", "127.0.0.1")), timeouts))
                        .isInstanceOf(SSLException.class);
            }
            try (CloseableHttpClient pooled = config.fineractHttpClient(properties(url, null))) {
                Client transport = config.fineractFeignTransport(pooled);
                assertThatThrownBy(() -> transport.execute(request(url), timeouts)).isInstanceOf(SSLException.class);
            }
        } finally {
            stub.stop();
        }
    }

    private FineractProperties properties(String url, Path truststore) {
        FineractSslProperties ssl = truststore == null ? new FineractSslProperties(null, null)
                : new FineractSslProperties(new FileSystemResource(truststore), "test-only");
        return new FineractProperties(URI.create(url), "test", "test", "test", true,
                new FineractHttpProperties(Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofMillis(100), 1, 1),
                new FineractRetryProperties(1, Duration.ofMillis(10), Duration.ofMillis(10), 0), ssl);
    }

    private Request request(String url) {
        return Request.create(Request.HttpMethod.GET, url + "/client", Map.of(), (Request.Body) null, null);
    }

    private void keytool(List<String> arguments) throws Exception {
        String executable = System.getProperty("os.name").startsWith("Windows") ? "keytool.exe" : "keytool";
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", executable).toString());
        command.addAll(arguments);
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        assertThat(process.waitFor(15, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).withFailMessage(new String(process.getInputStream().readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8)).isZero();
    }
}
