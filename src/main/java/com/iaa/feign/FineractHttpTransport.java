package com.iaa.feign;

import com.iaa.exception.BodyLimitExceededException;
import com.iaa.util.BodyLimitInputStream;
import feign.Client;
import feign.Request;
import feign.Response;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.apache.hc.client5.http.classic.ExecRuntime;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.config.Configurable;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.ChainElement;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.HttpHeaders;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.http.io.entity.HttpEntityWrapper;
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

    public static HttpClientBuilder limitResponseBodies(HttpClientBuilder builder, long maxBytes) {
        // Responses unwind the execution chain in reverse order. The inner guard sees wire bytes;
        // the outer guard sees the entity after HC5 has applied content decompression.
        return builder.addExecInterceptorAfter(ChainElement.COMPRESS.name(), "fineract-wire-body-limit",
                        (request, scope, chain) -> limitBody(chain.proceed(request, scope), scope.execRuntime, maxBytes, true))
                .addExecInterceptorFirst("fineract-decoded-body-limit",
                        (request, scope, chain) -> limitBody(chain.proceed(request, scope), scope.execRuntime, maxBytes, false));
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
        Timeout connectTimeout = Timeout.of(options.connectTimeout(), options.connectTimeoutUnit());
        Timeout readTimeout = Timeout.of(options.readTimeout(), options.readTimeoutUnit());
        ClassicHttpResponse upstream = null;
        boolean handedOff = false;
        try {
            long remainingMillis = Long.MAX_VALUE;
            if (deadlineOptions != null) {
                deadlineOptions.attach(exchange);
                remainingMillis = deadlineOptions.remainingMillis();
                deadlineOptions.recordTimeoutCaps(isCapped(connectTimeout, remainingMillis), isCapped(readTimeout, remainingMillis));
            }
            exchange.setConfig(RequestConfig.copy(defaults)
                    .setConnectionRequestTimeout(limit(defaults.getConnectionRequestTimeout(), remainingMillis))
                    .setConnectTimeout(limit(connectTimeout, remainingMillis))
                    .setResponseTimeout(limit(readTimeout, remainingMillis))
                    .build());
            if (deadlineOptions != null) {
                deadlineOptions.remainingMillis();
            }
            upstream = client.executeOpen(HttpHost.create(uri), exchange, null);
            if (deadlineOptions != null) {
                deadlineOptions.recordUpstreamStatus(upstream.getCode());
            }
            Response response = response(request, exchange, upstream, deadlineOptions);
            handedOff = true;
            return response;
        } catch (IOException | RuntimeException | Error failure) {
            if (upstream != null) {
                try {
                    close(upstream, exchange);
                } catch (IOException | RuntimeException closeFailure) {
                    failure.addSuppressed(closeFailure);
                }
            }
            throw failure;
        } finally {
            if (!handedOff) {
                detach(deadlineOptions, exchange);
            }
        }
    }

    private Response response(Request request, HttpUriRequestBase exchange, ClassicHttpResponse upstream,
                              FineractRequestOptions deadlineOptions) throws IOException {
        Map<String, Collection<String>> headers = new HashMap<>();
        for (Header header : upstream.getHeaders()) {
            headers.computeIfAbsent(header.getName(), name -> new ArrayList<>()).add(header.getValue());
        }
        Response.Builder builder = Response.builder().request(request).status(upstream.getCode())
                .reason(upstream.getReasonPhrase()).headers(headers);
        HttpEntity entity = upstream.getEntity();
        if (entity == null) {
            close(upstream, exchange);
            detach(deadlineOptions, exchange);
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
                        try {
                            super.close();
                        } finally {
                            detach(deadlineOptions, exchange);
                        }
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

    private static boolean isCapped(Timeout configured, long remainingMillis) {
        return configured.isDisabled() || configured.toMilliseconds() > remainingMillis;
    }

    private static void detach(FineractRequestOptions options, HttpUriRequestBase exchange) {
        if (options != null) {
            options.detach(exchange);
        }
    }

    private static ClassicHttpResponse limitBody(ClassicHttpResponse response, ExecRuntime runtime, long maxBytes,
                                                 boolean upstreamOfDecompression) throws IOException {
        HttpEntity entity = response.getEntity();
        if (entity == null) {
            return response;
        }
        if (entity.getContentLength() > maxBytes) {
            // HC5 discards the endpoint if an execution interceptor fails.
            throw new BodyLimitExceededException();
        }
        if (upstreamOfDecompression && entity.getContentEncoding() == null) {
            return response;
        }

        response.setEntity(new HttpEntityWrapper(entity) {
            @Override
            public InputStream getContent() throws IOException {
                return new BodyLimitInputStream(super.getContent(), maxBytes);
            }

            @Override
            public void writeTo(OutputStream output) throws IOException {
                try (InputStream body = getContent()) {
                    body.transferTo(output);
                }
            }

            @Override
            public void close() throws IOException {
                // Abort before entity close can drain unread bytes. If EOF released the lease,
                // the runtime no longer owns it and discardEndpoint has no effect.
                runtime.discardEndpoint();
                super.close();
            }
        });
        return response;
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
