package com.iaa.service;

import com.iaa.config.FineractProperties;
import com.iaa.config.FineractResilienceConfiguration;
import com.iaa.config.FineractRetryProperties;
import com.iaa.exception.ErrorCode;
import com.iaa.exception.FineractException;
import com.iaa.exception.FineractException.Kind;
import com.iaa.exception.LoanException;
import com.iaa.feign.FineractRequestOptions;
import com.iaa.filter.CorrelationIdFilter;
import feign.FeignException;
import feign.Request;
import feign.codec.DecodeException;
import feign.codec.EncodeException;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.ratelimiter.RateLimiterRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.channels.ClosedByInterruptException;
import java.security.cert.CertificateException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.zip.ZipException;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLPeerUnverifiedException;
import lombok.extern.slf4j.Slf4j;
import org.apache.hc.client5.http.ClientProtocolException;
import org.apache.hc.core5.http.ConnectionClosedException;
import org.apache.hc.core5.http.ConnectionRequestTimeoutException;
import org.apache.hc.core5.http.MalformedChunkCodingException;
import org.apache.hc.core5.http.NoHttpResponseException;
import org.slf4j.MDC;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class FineractGatewayService {
    private static final long MIN_ATTEMPT_NANOS = TimeUnit.MILLISECONDS.toNanos(1);

    public enum Operation {
        CUSTOMER, PRODUCT, BUSINESS_DATE, CALCULATE_SCHEDULE
    }

    private final FineractProperties properties;
    private final CircuitBreaker circuit;
    private final RateLimiter rateLimiter;
    private final Bulkhead bulkhead;
    private final MeterRegistry metrics;

    public FineractGatewayService(FineractProperties properties, CircuitBreakerRegistry circuits,
                                  RateLimiterRegistry rateLimiters, BulkheadRegistry bulkheads, MeterRegistry metrics) {
        this.properties = properties;
        this.metrics = metrics;
        String backend = FineractResilienceConfiguration.FINERACT;
        circuit = circuits.circuitBreaker(backend);
        rateLimiter = rateLimiters.rateLimiter(backend);
        bulkhead = bulkheads.bulkhead(backend);
        circuit.getEventPublisher().onStateTransition(event -> log.atInfo()
                .addKeyValue("transition", event.getStateTransition()).log("Fineract circuit changed state"));
    }

    public <T> T execute(Operation operation, LoanRequestDeadlineService deadline, Function<Request.Options, T> call) {
        // Retry wraps each attempt. A worker holds the bulkhead through HTTP exchange and response validation.
        for (int number = 1; ; number++) {
            if (deadline.remainingNanos() < MIN_ATTEMPT_NANOS) {
                throw new LoanException(ErrorCode.CBS_TIMEOUT);
            }
            try {
                return awaitAttempt(operation, deadline, number, call);
            } catch (FineractException failure) {
                if (!failure.isRetryable() || number >= properties.getRetry().getMaxAttempts()) {
                    throw failure;
                }
                backoff(operation, deadline, number);
            }
        }
    }

    private <T> T awaitAttempt(Operation operation, LoanRequestDeadlineService deadline, int number,
                               Function<Request.Options, T> call) {
        FineractRequestOptions options = new FineractRequestOptions(
                properties.getHttp().getConnectTimeout(), properties.getHttp().getReadTimeout(), deadline.expiresAt());
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        CompletableFuture<T> result = new CompletableFuture<>();
        if (!bulkhead.tryAcquirePermission()) {
            throw new LoanException(ErrorCode.CBS_UNAVAILABLE);
        }
        Thread worker;
        try {
            worker = Thread.ofVirtual().inheritInheritableThreadLocals(false).start(() -> {
                try {
                    result.complete(runAttempt(operation, deadline, number, call, options, correlationId));
                } catch (Throwable failure) {
                    result.completeExceptionally(failure);
                }
            });
        } catch (RuntimeException | Error failure) {
            bulkhead.releasePermission();
            throw failure;
        }
        try {
            T value = result.get(deadline.remainingNanos(), TimeUnit.NANOSECONDS);
            deadline.remainingNanos();
            return value;
        } catch (TimeoutException | InterruptedException failure) {
            if (failure instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new LoanException(ErrorCode.CBS_TIMEOUT);
        } catch (ExecutionException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof Error error) {
                throw error;
            }
            deadline.remainingNanos();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException("Fineract worker failed", cause);
        } finally {
            if (!result.isDone()) {
                try {
                    options.cancel();
                } catch (RuntimeException failure) {
                    log.atWarn().addKeyValue("exceptionType", failure.getClass().getSimpleName())
                            .log("Unable to cancel the Fineract HTTP exchange");
                } finally {
                    worker.interrupt();
                }
            }
        }
    }

    private <T> T runAttempt(Operation operation, LoanRequestDeadlineService deadline, int number,
                             Function<Request.Options, T> call, FineractRequestOptions options, String correlationId) {
        try (MDC.MDCCloseable ignored = MDC.putCloseable(CorrelationIdFilter.MDC_KEY, correlationId)) {
            return circuit.executeSupplier(() -> attempt(operation, deadline, number, call, options));
        } catch (CallNotPermittedException failure) {
            throw new LoanException(ErrorCode.CBS_CIRCUIT_OPEN);
        } finally {
            bulkhead.onComplete();
        }
    }

    private <T> T attempt(Operation operation, LoanRequestDeadlineService deadline, int number,
                          Function<Request.Options, T> call, FineractRequestOptions options) {
        deadline.remainingNanos();
        if (!rateLimiter.acquirePermission()) {
            metrics.counter("cbs.rate.limit.rejections", "operation", operation.name()).increment();
            throw new LoanException(ErrorCode.CBS_RATE_LIMITED);
        }
        deadline.remainingNanos();

        long start = System.nanoTime();
        try {
            if (number > 1) {
                metrics.counter("cbs.retries", "operation", operation.name()).increment();
            }
            T value = call.apply(options);
            deadline.remainingNanos();
            record(operation, number, start, options.upstreamStatus(), null);
            return value;
        } catch (FeignException failure) {
            FineractException mapped = transportFailure(failure, deadline, options);
            record(operation, number, start, mapped.getUpstreamStatus(), mapped);
            throw mapped;
        } catch (LoanException failure) {
            int status = failure instanceof FineractException fineract && fineract.getUpstreamStatus() > 0
                    ? fineract.getUpstreamStatus() : options.upstreamStatus();
            record(operation, number, start, status, failure);
            throw failure;
        }
    }

    private void backoff(Operation operation, LoanRequestDeadlineService deadline, int number) {
        FineractRetryProperties retry = properties.getRetry();
        double jitter = 1 + ThreadLocalRandom.current().nextDouble(-1, 1) * retry.getJitter();
        double exponential = Math.scalb((double) retry.getInitialDelay().toNanos(), number - 1);
        long wait = Math.max(1, (long) Math.min(retry.getMaxDelay().toNanos(), exponential * jitter));
        if (wait > deadline.remainingNanos() - MIN_ATTEMPT_NANOS) {
            throw new LoanException(ErrorCode.CBS_TIMEOUT);
        }
        log.atInfo().addKeyValue("operation", operation).addKeyValue("nextAttempt", number + 1)
                .addKeyValue("backoffMs", Duration.ofNanos(wait).toMillis()).log("Retrying Fineract operation");
        try {
            TimeUnit.NANOSECONDS.sleep(wait);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new LoanException(ErrorCode.CBS_TIMEOUT);
        }
    }

    private FineractException transportFailure(FeignException failure, LoanRequestDeadlineService deadline,
                                              FineractRequestOptions options) {
        int status = options.upstreamStatus() > 0 ? options.upstreamStatus() : Math.max(0, failure.status());
        if (hasCause(failure, ConnectionRequestTimeoutException.class)) {
            return new FineractException(ErrorCode.CBS_TIMEOUT, Kind.LOCAL, status);
        }
        if (hasCause(failure, CertificateException.class) || hasCause(failure, SSLPeerUnverifiedException.class)) {
            return new FineractException(ErrorCode.CBS_INTEGRATION_ERROR, Kind.INTEGRATION_CONFIGURATION, status);
        }
        if (options.isCancelled() || Thread.currentThread().isInterrupted() || hasCause(failure, ClosedByInterruptException.class)
                || hasCause(failure, InterruptedException.class)) {
            return new FineractException(ErrorCode.CBS_TIMEOUT, Kind.LOCAL, status);
        }
        if (hasCause(failure, SocketTimeoutException.class)) {
            return new FineractException(ErrorCode.CBS_TIMEOUT, Kind.TRANSIENT, status);
        }
        if (deadline.isExpired()) {
            return new FineractException(ErrorCode.CBS_TIMEOUT, Kind.LOCAL, status);
        }
        if (failure instanceof EncodeException) {
            return new FineractException(ErrorCode.CBS_INTEGRATION_ERROR, Kind.INVALID_REQUEST, status);
        }
        if (hasCause(failure, MalformedChunkCodingException.class) || hasCause(failure, ClientProtocolException.class)
                || hasCause(failure, ZipException.class)
                || (status >= 200 && hasCause(failure, ConnectionClosedException.class))) {
            return new FineractException(ErrorCode.CBS_INTEGRATION_ERROR, Kind.MALFORMED_RESPONSE, status);
        }
        if (hasCause(failure, SocketException.class) || hasCause(failure, NoHttpResponseException.class)
                || hasCause(failure, ConnectionClosedException.class)) {
            return new FineractException(ErrorCode.CBS_UNAVAILABLE, Kind.TRANSIENT, status);
        }
        if (hasCause(failure, SSLException.class)) {
            return new FineractException(ErrorCode.CBS_INTEGRATION_ERROR, Kind.INTEGRATION_CONFIGURATION, status);
        }
        Kind kind = failure instanceof DecodeException || status >= 200
                ? Kind.MALFORMED_RESPONSE : Kind.INTEGRATION_CONFIGURATION;
        return new FineractException(ErrorCode.CBS_INTEGRATION_ERROR, kind, status);
    }

    private boolean hasCause(Throwable failure, Class<? extends Throwable> type) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (type.isInstance(current)) {
                return true;
            }
        }
        return false;
    }

    private void record(Operation operation, int number, long start, int upstreamStatus, LoanException failure) {
        String outcome = failure == null ? "success" : failure.getCode().name();
        long elapsed = System.nanoTime() - start;
        Timer.builder("cbs.attempt.duration").tag("operation", operation.name()).tag("outcome", outcome)
                .register(metrics).record(elapsed, TimeUnit.NANOSECONDS);
        if (failure != null) {
            metrics.counter("cbs.failures", "operation", operation.name(), "outcome", outcome).increment();
        }
        LoggingEventBuilder event = log.atInfo().addKeyValue("operation", operation).addKeyValue("attempt", number)
                .addKeyValue("outcome", outcome).addKeyValue("durationMs", TimeUnit.NANOSECONDS.toMillis(elapsed));
        if (upstreamStatus > 0) {
            event.addKeyValue("upstreamStatus", upstreamStatus);
        }
        if (failure instanceof FineractException fineract) {
            event.addKeyValue("failureKind", fineract.getKind());
        }
        event.log("Fineract attempt completed");
    }
}
