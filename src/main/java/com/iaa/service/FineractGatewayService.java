package com.iaa.service;

import com.iaa.config.FineractProperties;
import com.iaa.config.FineractResilienceConfiguration;
import com.iaa.config.FineractRetryProperties;
import com.iaa.exception.ErrorCode;
import com.iaa.exception.FineractException;
import com.iaa.exception.LoanException;
import com.iaa.filter.CorrelationIdFilter;
import feign.FeignException;
import feign.Request;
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
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import javax.net.ssl.SSLException;
import lombok.extern.slf4j.Slf4j;
import org.apache.hc.core5.http.ConnectionClosedException;
import org.apache.hc.core5.http.ConnectionRequestTimeoutException;
import org.apache.hc.core5.http.NoHttpResponseException;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class FineractGatewayService {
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
        String backend = FineractResilienceConfiguration.BACKEND;
        circuit = circuits.circuitBreaker(backend);
        rateLimiter = rateLimiters.rateLimiter(backend);
        bulkhead = bulkheads.bulkhead(backend);
        circuit.getEventPublisher().onStateTransition(event -> log.atInfo()
                .addKeyValue("transition", event.getStateTransition()).log("Fineract circuit changed state"));
    }

    public <T> T execute(Operation operation, LoanRequestDeadlineService deadline, Function<Request.Options, T> call) {
        // Retry wraps each attempt. A worker holds the bulkhead through HTTP exchange and response validation.
        for (int number = 1; ; number++) {
            deadline.remainingNanos();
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
        if (!bulkhead.tryAcquirePermission()) {
            throw new LoanException(ErrorCode.CBS_UNAVAILABLE);
        }
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        CompletableFuture<T> result = new CompletableFuture<>();
        Thread worker = Thread.startVirtualThread(() -> {
            try {
                result.complete(runAttempt(operation, deadline, number, call, correlationId));
            } catch (Throwable failure) {
                result.completeExceptionally(failure);
            }
        });
        try {
            return result.get(deadline.remainingNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException | InterruptedException failure) {
            if (failure instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new LoanException(ErrorCode.CBS_TIMEOUT);
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (failure.getCause() instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException("Fineract worker failed", failure.getCause());
        } finally {
            if (!result.isDone()) {
                worker.interrupt();
            }
        }
    }

    private <T> T runAttempt(Operation operation, LoanRequestDeadlineService deadline, int number,
                             Function<Request.Options, T> call, String correlationId) {
        try (MDC.MDCCloseable ignored = MDC.putCloseable(CorrelationIdFilter.MDC_KEY, correlationId)) {
            return circuit.executeSupplier(() -> attempt(operation, deadline, number, call));
        } catch (CallNotPermittedException failure) {
            throw new LoanException(ErrorCode.CBS_CIRCUIT_OPEN);
        } finally {
            bulkhead.onComplete();
        }
    }

    private <T> T attempt(Operation operation, LoanRequestDeadlineService deadline, int number,
                          Function<Request.Options, T> call) {
        deadline.remainingNanos();
        if (!rateLimiter.acquirePermission()) {
            metrics.counter("cbs.rate.limit.rejections", "operation", operation.name()).increment();
            throw new LoanException(ErrorCode.CBS_RATE_LIMITED);
        }
        long remaining = deadline.remainingNanos();
        Request.Options options = new Request.Options(Math.min(properties.getHttp().getConnectTimeout().toNanos(), remaining),
                TimeUnit.NANOSECONDS, Math.min(properties.getHttp().getReadTimeout().toNanos(), remaining),
                TimeUnit.NANOSECONDS, false);

        long start = System.nanoTime();
        try {
            if (number > 1) {
                metrics.counter("cbs.retries", "operation", operation.name()).increment();
            }
            T value = call.apply(options);
            deadline.remainingNanos();
            record(operation, number, start, "success", 200);
            return value;
        } catch (FeignException failure) {
            FineractException mapped = transportFailure(failure);
            record(operation, number, start, mapped.getCode().name(), mapped.getUpstreamStatus());
            throw mapped;
        } catch (LoanException failure) {
            int status = failure instanceof FineractException fineract ? fineract.getUpstreamStatus() : 0;
            record(operation, number, start, failure.getCode().name(), status);
            throw failure;
        }
    }

    private void backoff(Operation operation, LoanRequestDeadlineService deadline, int number) {
        FineractRetryProperties retry = properties.getRetry();
        double jitter = 1 + ThreadLocalRandom.current().nextDouble(-1, 1) * retry.getJitter();
        double exponential = Math.scalb((double) retry.getInitialDelay().toNanos(), number - 1);
        long wait = Math.max(1, (long) Math.min(retry.getMaxDelay().toNanos(), exponential * jitter));
        if (wait >= deadline.remainingNanos()) {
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

    private FineractException transportFailure(FeignException failure) {
        if (hasCause(failure, SSLException.class)) {
            return new FineractException(ErrorCode.CBS_INTEGRATION_ERROR, false, 0);
        }
        if (hasCause(failure, ConnectionRequestTimeoutException.class)) {
            return new FineractException(ErrorCode.CBS_TIMEOUT, false, 0);
        }
        if (hasCause(failure, SocketTimeoutException.class)) {
            return new FineractException(ErrorCode.CBS_TIMEOUT, true, 0);
        }
        if (hasCause(failure, SocketException.class) || hasCause(failure, NoHttpResponseException.class)
                || hasCause(failure, ConnectionClosedException.class)) {
            return new FineractException(ErrorCode.CBS_UNAVAILABLE, true, 0);
        }
        return new FineractException(ErrorCode.CBS_INTEGRATION_ERROR, false, Math.max(0, failure.status()));
    }

    private boolean hasCause(Throwable failure, Class<? extends Throwable> type) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (type.isInstance(current)) {
                return true;
            }
        }
        return false;
    }

    private void record(Operation operation, int number, long start, String outcome, int upstreamStatus) {
        long elapsed = System.nanoTime() - start;
        Timer.builder("cbs.attempt.duration").tag("operation", operation.name()).tag("outcome", outcome)
                .register(metrics).record(elapsed, TimeUnit.NANOSECONDS);
        if (!"success".equals(outcome)) {
            metrics.counter("cbs.failures", "operation", operation.name(), "outcome", outcome).increment();
        }
        log.atInfo().addKeyValue("operation", operation).addKeyValue("attempt", number)
                .addKeyValue("upstreamStatus", upstreamStatus).addKeyValue("outcome", outcome)
                .addKeyValue("durationMs", TimeUnit.NANOSECONDS.toMillis(elapsed)).log("Fineract attempt completed");
    }
}
