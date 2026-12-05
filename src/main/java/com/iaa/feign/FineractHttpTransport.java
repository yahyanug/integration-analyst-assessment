package com.iaa.feign;

import feign.Client;
import feign.Request;
import feign.Response;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.config.Configurable;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.HttpHeaders;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.io.CloseMode;
import org.apache.hc.core5.io.ModalCloseable;
import org.apache.hc.core5.util.Timeout;

public final class FineractHttpTransport implements Client {
    private final CloseableHttpClient client;
    private final RequestConfig defaults;

    public FineractHttpTransport(CloseableHttpClient client) {
        this.client = client;
        this.defaults = client instanceof Configurable configurable ? configurable.getConfig() : RequestConfig.DEFAULT;
    }

    @Override
    public Response execute(Request request, Request.Options options) throws IOException {
        URI uri = URI.create(request.url());
        HttpUriRequestBase exchange = new HttpUriRequestBase(request.httpMethod().name(), uri);
        request.headers().forEach((name, values) -> {
            if (!HttpHeaders.CONTENT_LENGTH.equalsIgnoreCase(name) && !HttpHeaders.TRANSFER_ENCODING.equalsIgnoreCase(name)) {
                values.forEach(value -> exchange.addHeader(name, value));
            }
        });
        if (request.body() != null) {
            exchange.setEntity(new ByteArrayEntity(request.body(), null));
        }

        FineractRequestOptions deadlineOptions = options instanceof FineractRequestOptions boundedOptions
                ? boundedOptions : null;
        long remainingMillis = Long.MAX_VALUE;
        if (deadlineOptions != null) {
            deadlineOptions.attach(exchange);
            remainingMillis = deadlineOptions.remainingMillis();
        }
        exchange.setConfig(RequestConfig.copy(defaults)
                .setConnectionRequestTimeout(limit(defaults.getConnectionRequestTimeout(), remainingMillis))
                .setConnectTimeout(limit(Timeout.of(options.connectTimeout(), options.connectTimeoutUnit()), remainingMillis))
                .setResponseTimeout(limit(Timeout.of(options.readTimeout(), options.readTimeoutUnit()), remainingMillis))
                .build());

        ClassicHttpResponse upstream = client.executeOpen(HttpHost.create(uri), exchange, null);
        try {
            if (deadlineOptions != null) {
                deadlineOptions.recordUpstreamStatus(upstream.getCode());
            }
            return response(request, exchange, upstream);
        } catch (IOException | RuntimeException | Error failure) {
            try {
                close(upstream, exchange);
            } catch (IOException | RuntimeException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
    }

    private Response response(Request request, HttpUriRequestBase exchange, ClassicHttpResponse upstream) throws IOException {
        Map<String, Collection<String>> headers = new HashMap<>();
        for (Header header : upstream.getHeaders()) {
            headers.computeIfAbsent(header.getName(), name -> new ArrayList<>()).add(header.getValue());
        }
        Response.Builder builder = Response.builder().request(request).status(upstream.getCode())
                .reason(upstream.getReasonPhrase()).headers(headers);
        HttpEntity entity = upstream.getEntity();
        if (entity == null) {
            close(upstream, exchange);
            return builder.build();
        }
        long length = entity.getContentLength();
        Integer bodyLength = length >= 0 && length <= Integer.MAX_VALUE ? (int) length : null;
        InputStream stream = new FilterInputStream(entity.getContent()) {
            private boolean closed;

            @Override
            public void close() throws IOException {
                if (!closed) {
                    closed = true;
                    try {
                        FineractHttpTransport.close(upstream, exchange);
                    } finally {
                        super.close();
                    }
                }
            }
        };
        return builder.body(stream, bodyLength).build();
    }

    private static Timeout limit(Timeout configured, long remainingMillis) {
        if (remainingMillis == Long.MAX_VALUE) {
            return configured;
        }
        if (configured == null || configured.isDisabled()) {
            return Timeout.of(remainingMillis, TimeUnit.MILLISECONDS);
        }
        return Timeout.of(Math.min(Math.max(1, configured.toMilliseconds()), remainingMillis), TimeUnit.MILLISECONDS);
    }

    private static void close(ClassicHttpResponse upstream, HttpUriRequestBase exchange) throws IOException {
        // HC5 releases a fully read body at EOF. An unfinished response must not be drained on close.
        if (upstream instanceof ModalCloseable closeable) {
            closeable.close(CloseMode.IMMEDIATE);
        } else {
            exchange.cancel();
            upstream.close();
        }
    }
}
