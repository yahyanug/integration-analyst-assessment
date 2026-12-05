package com.iaa.service;

import com.iaa.config.FineractProperties;
import com.iaa.config.FineractResilienceConfiguration;
import com.iaa.config.FineractRetryProperties;
import com.iaa.exception.BodyLimitExceededException;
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
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import java.io.IOException;
import java.net.BindException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.channels.ClosedByInterruptException;
import java.security.cert.CertificateException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.Function;
import java.util.zip.ZipException;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLPeerUnverifiedException;
import lombok.extern.slf4j.Slf4j;
import org.apache.hc.client5.http.ClientProtocolException;
import org.apache.hc.client5.http.ConnectTimeoutException;
import org.apache.hc.core5.http.ConnectionClosedException;
import org.apache.hc.core5.http.ConnectionRequestTimeoutException;
import org.apache.hc.core5.http.MalformedChunkCodingException;
import org.apache.hc.core5.http.NoHttpResponseException;
import org.slf4j.MDC;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.stereotype.Component;
import tools.jackson.core.exc.StreamConstraintsException;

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
    private final OperationMeters[] meters;

    public FineractGatewayService(FineractProperties properties, CircuitBreakerRegistry circuits,
                                  RateLimiterRegistry rateLimiters, BulkheadRegistry bulkheads, MeterRegistry metrics) {
        this.properties = properties;
        Operation[] operations = Operation.values();
        meters = new OperationMeters[operations.length];
        for (Operation operation : operations) {
            meters[operation.ordinal()] = new OperationMeters(metrics, operation);
        }
        String backend = FineractResilienceConfiguration.FINERACT;
        circuit = circuits.circuitBreaker(backend);
        rateLimiter = rateLimiters.rateLimiter(backend);
        bulkhead = bulkheads.bulkhead(backend);
        circuit.getEventPublisher().onStateTransition(event -> log.atInfo()
                .addKeyValue("transition", event.getStateTransition()).log("Fineract circuit changed state"));
    }

    public <T> T execute(Operation operation, LoanRequestDeadlineService deadline, Function<Request.Options, T> call) {
        try {
            return executeWithinBudget(operation, deadline, call);
        } catch (FineractException failure) {
            if (failure.getKind() == Kind.DEADLINE) {
                meters[operation.ordinal()].deadlineExhausted.increment();
            }
            throw failure;
        }
    }

    private <T> T executeWithinBudget(Operation operation, LoanRequestDeadlineService deadline, Function<Request.Options, T> call) {
        // Retry wraps each attempt. A worker holds the bulkhead through HTTP exchange and response validation.
        int maxRetries = properties.getRetry().getMaxAttempts() - 1;
        FineractException firstFailure = null;
        for (int number = 1; ; number++) {
            requireAttemptBudget(deadline);
            try {
                return awaitAttempt(operation, deadline, number, call);
            } catch (FineractException failure) {
                if (!failure.isRetryable()) {
                    throw failure;
                }
                if (firstFailure == null) {
                    firstFailure = failure;
                }
                if (!deadline.tryReserveRetry(maxRetries)) {
                    throw firstFailure;
                }
                backoff(operation, deadline, number);
            }
        }
    }

    private void requireAttemptBudget(LoanRequestDeadlineService deadline) {
        if (deadline.remainingNanos() < MIN_ATTEMPT_NANOS) {
            throw new FineractException(ErrorCode.CBS_TIMEOUT, Kind.DEADLINE, 0);
        }
    }

    private <T> T awaitAttempt(Operation operation, LoanRequestDeadlineService deadline, int number,
                               Function<Request.Options, T> call) {
        if (!bulkhead.tryAcquirePermission()) {
            meters[operation.ordinal()].bulkheadRejected.increment();
            throw new LoanException(ErrorCode.CBS_UNAVAILABLE);
        }
        FineractRequestOptions options;
        CompletableFuture<T> result;
        Thread worker;
        try {
            requireAttemptBudget(deadline);
            options = new FineractRequestOptions(properties.getHttp().getConnectTimeout(),
                    properties.getHttp().getReadTimeout(), deadline.expiresAt());
            result = new CompletableFuture<>();
            String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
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
        } catch (TimeoutException failure) {
            throw new FineractException(ErrorCode.CBS_TIMEOUT, Kind.DEADLINE, 0);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new FineractException(ErrorCode.CBS_TIMEOUT, Kind.LOCAL, 0);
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
            if (result.cancel(false)) {
                boolean interrupted = Thread.currentThread().isInterrupted();
                try {
                    options.cancel();
                } catch (RuntimeException failure) {
                    log.atWarn().addKeyValue("exceptionType", failure.getClass().getSimpleName())
                            .log("Unable to cancel the Fineract HTTP exchange");
                } finally {
                    worker.interrupt();
                    if (interrupted) {
                        Thread.currentThread().interrupt();
                    }
                }
                meters[operation.ordinal()].recordCancellation(interrupted);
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
        requireAttemptBudget(deadline);
        OperationMeters operationMeters = meters[operation.ordinal()];
        if (!rateLimiter.acquirePermission()) {
            operationMeters.rateLimitRejected.increment();
            throw new LoanException(ErrorCode.CBS_RATE_LIMITED);
        }
        requireAttemptBudget(deadline);

        long start = System.nanoTime();
        try {
            if (number > 1) {
                operationMeters.recordRetry();
            }
            T value = call.apply(options);
            deadline.remainingNanos();
            record(operation, number, start, options.upstreamStatus(), null);
            return value;
        } catch (FeignException failure) {
            operationMeters.recordPayloadRejection(failure);
            FineractException mapped = transportFailure(failure, deadline, options);
            record(operation, number, start, mapped.getUpstreamStatus(), mapped);
            throw mapped;
        } catch (LoanException failure) {
            operationMeters.recordPayloadRejection(failure);
            int status = failure instanceof FineractException fineract && fineract.getUpstreamStatus() > 0
                    ? fineract.getUpstreamStatus() : options.upstreamStatus();
            Kind timeoutKind = !isPayloadLimit(failure) && hasCause(failure, IOException.class)
                    ? localTimeoutKind(failure, deadline, options) : null;
            LoanException classified = timeoutKind == null ? failure
                    : new FineractException(ErrorCode.CBS_TIMEOUT, timeoutKind, status);
            record(operation, number, start, status, classified);
            throw classified;
        }
    }

    private void backoff(Operation operation, LoanRequestDeadlineService deadline, int number) {
        FineractRetryProperties retry = properties.getRetry();
        double jitter = 1 + ThreadLocalRandom.current().nextDouble(-1, 1) * retry.getJitter();
        double exponential = Math.scalb((double) retry.getInitialDelay().toNanos(), number - 1);
        long wait = Math.max(1, (long) Math.min(retry.getMaxDelay().toNanos(), exponential * jitter));
        requireBackoffBudget(deadline, wait);
        log.atInfo().addKeyValue("operation", operation).addKeyValue("nextAttempt", number + 1)
                .addKeyValue("backoffMs", TimeUnit.NANOSECONDS.toMillis(wait)).log("Retrying Fineract operation");
        requireBackoffBudget(deadline, wait);
        try {
            TimeUnit.NANOSECONDS.sleep(wait);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new FineractException(ErrorCode.CBS_TIMEOUT, Kind.LOCAL, 0);
        }
    }

    private void requireBackoffBudget(LoanRequestDeadlineService deadline, long wait) {
        if (wait > deadline.remainingNanos() - MIN_ATTEMPT_NANOS) {
            throw new FineractException(ErrorCode.CBS_TIMEOUT, Kind.DEADLINE, 0);
        }
    }

    private FineractException transportFailure(FeignException failure, LoanRequestDeadlineService deadline,
                                              FineractRequestOptions options) {
        int status = options.upstreamStatus() > 0 ? options.upstreamStatus() : Math.max(0, failure.status());
        if (isPayloadLimit(failure)) {
            return new FineractException(ErrorCode.CBS_INTEGRATION_ERROR, Kind.MALFORMED_RESPONSE, status);
        }
        Kind timeoutKind = localTimeoutKind(failure, deadline, options);
        if (timeoutKind != null) {
            return new FineractException(ErrorCode.CBS_TIMEOUT, timeoutKind, status);
        }
        if (hasCause(failure, ConnectionRequestTimeoutException.class)) {
            return new FineractException(ErrorCode.CBS_TIMEOUT, Kind.LOCAL, status);
        }
        if (hasCause(failure, BindException.class)) {
            return new FineractException(ErrorCode.CBS_UNAVAILABLE, Kind.LOCAL, status);
        }
        if (hasCause(failure, CertificateException.class) || hasCause(failure, SSLPeerUnverifiedException.class)) {
            return new FineractException(ErrorCode.CBS_INTEGRATION_ERROR, Kind.INTEGRATION_CONFIGURATION, status);
        }
        if (hasCause(failure, SocketTimeoutException.class)) {
            return new FineractException(ErrorCode.CBS_TIMEOUT, Kind.TRANSIENT, status);
        }
        if (deadline.isExpired()) {
            return new FineractException(ErrorCode.CBS_TIMEOUT, Kind.DEADLINE, status);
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

    private Kind localTimeoutKind(Throwable failure, LoanRequestDeadlineService deadline, FineractRequestOptions options) {
        if (options.isCancelled()) {
            return deadline.isExpired() ? Kind.DEADLINE : Kind.LOCAL;
        }
        if (Thread.currentThread().isInterrupted() || hasCause(failure, ClosedByInterruptException.class)
                || hasCause(failure, InterruptedException.class)) {
            Thread.currentThread().interrupt();
            return Kind.LOCAL;
        }
        if (hasCause(failure, SocketTimeoutException.class)) {
            boolean capped = hasCause(failure, ConnectTimeoutException.class)
                    ? options.isConnectTimeoutCapped() : options.isReadTimeoutCapped();
            return capped ? Kind.DEADLINE : null;
        }
        return null;
    }

    private static boolean isPayloadLimit(Throwable failure) {
        return hasCause(failure, BodyLimitExceededException.class) || hasCause(failure, StreamConstraintsException.class);
    }

    private static boolean hasCause(Throwable failure, Class<? extends Throwable> type) {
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
        meters[operation.ordinal()].recordAttempt(elapsed, failure);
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

    private static final class OperationMeters {
        private final MeterRegistry registry;
        private final Tags tags;
        private final Timer successDuration;
        private final Counter bulkheadRejected;
        private final Counter rateLimitRejected;
        private final Counter deadlineExhausted;
        private final Counter deadlineCancellation;
        private final Counter interruptedCancellation;
        private final Counter bodyRejected;
        private final Counter jsonRejected;
        private final AtomicReferenceArray<FailureMeters> failures = new AtomicReferenceArray<>(ErrorCode.values().length);
        private volatile Counter retries;

        private OperationMeters(MeterRegistry registry, Operation operation) {
            this.registry = registry;
            tags = Tags.of("operation", operation.name());
            successDuration = registry.timer("cbs.attempt.duration", tags.and("outcome", "success"));
            bulkheadRejected = registry.counter("cbs.bulkhead.rejections", tags);
            rateLimitRejected = registry.counter("cbs.rate.limit.rejections", tags);
            deadlineExhausted = registry.counter("cbs.deadline.exhausted", tags);
            deadlineCancellation = registry.counter("cbs.cancellations", tags.and("reason", "deadline"));
            interruptedCancellation = registry.counter("cbs.cancellations", tags.and("reason", "interrupted"));
            bodyRejected = registry.counter("cbs.payload.rejections", tags.and("reason", "bytes"));
            jsonRejected = registry.counter("cbs.payload.rejections", tags.and("reason", "json"));
        }

        private void recordCancellation(boolean interrupted) {
            (interrupted ? interruptedCancellation : deadlineCancellation).increment();
        }

        private void recordPayloadRejection(Throwable failure) {
            if (hasCause(failure, BodyLimitExceededException.class)) {
                bodyRejected.increment();
            } else if (hasCause(failure, StreamConstraintsException.class)) {
                jsonRejected.increment();
            }
        }

        private void recordRetry() {
            Counter counter = retries;
            (counter == null ? registerRetries() : counter).increment();
        }

        private synchronized Counter registerRetries() {
            if (retries == null) {
                retries = registry.counter("cbs.retries", tags);
            }
            return retries;
        }

        private void recordAttempt(long elapsed, LoanException failure) {
            if (failure == null) {
                successDuration.record(elapsed, TimeUnit.NANOSECONDS);
                return;
            }
            ErrorCode code = failure.getCode();
            FailureMeters result = failures.get(code.ordinal());
            if (result == null) {
                result = registerFailure(code);
            }
            result.duration().record(elapsed, TimeUnit.NANOSECONDS);
            result.count().increment();
        }

        private synchronized FailureMeters registerFailure(ErrorCode code) {
            FailureMeters result = failures.get(code.ordinal());
            if (result == null) {
                Tags outcome = tags.and("outcome", code.name());
                result = new FailureMeters(registry.timer("cbs.attempt.duration", outcome), registry.counter("cbs.failures", outcome));
                failures.set(code.ordinal(), result);
            }
            return result;
        }
    }

    private record FailureMeters(Timer duration, Counter count) {
    }
}
