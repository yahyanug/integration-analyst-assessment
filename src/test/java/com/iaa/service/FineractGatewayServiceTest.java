package com.iaa.service;

import com.iaa.config.FineractHttpProperties;
import com.iaa.config.FineractProperties;
import com.iaa.config.FineractRetryProperties;
import com.iaa.config.FineractSslProperties;
import com.iaa.exception.ErrorCode;
import com.iaa.exception.FineractException;
import com.iaa.exception.LoanException;
import com.iaa.service.FineractGatewayService.Operation;
import feign.Request;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.ratelimiter.RateLimiterConfig;
import io.github.resilience4j.ratelimiter.RateLimiterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FineractGatewayServiceTest {
    private static final String BACKEND = "fineract";
    private final CircuitBreakerRegistry circuits = CircuitBreakerRegistry.of(CircuitBreakerConfig.custom()
            .slidingWindowSize(2).minimumNumberOfCalls(2).failureRateThreshold(50)
            .permittedNumberOfCallsInHalfOpenState(2)
            .ignoreException(failure -> !(failure instanceof FineractException))
            .build());
    private final BulkheadRegistry bulkheads = BulkheadRegistry.of(BulkheadConfig.custom()
            .maxConcurrentCalls(1).maxWaitDuration(Duration.ZERO).build());
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    @Test
    void rateLimitAppliesToRetriesAndRejectedAttemptsDoNotReachCbs() {
        FineractGatewayService gateway = gateway(1, Duration.ofMillis(5));
        Function<Request.Options, String> external = outbound();
        when(external.apply(any())).thenThrow(transientFailure());

        assertCode(() -> gateway.execute(Operation.CUSTOMER, deadline(), external), ErrorCode.CBS_RATE_LIMITED);
        verify(external, times(1)).apply(any());
        assertThat(meters.get("cbs.rate.limit.rejections").tag("operation", "CUSTOMER").counter().count()).isEqualTo(1);
        assertThat(meters.find("cbs.retries").counter()).isNull();
        assertThat(circuits.circuitBreaker(BACKEND).getMetrics().getNumberOfFailedCalls()).isEqualTo(1);
    }

    @Test
    void circuitOpensOnTransientFailuresAndCanRecoverThroughHalfOpen() {
        FineractGatewayService gateway = gateway(20, Duration.ofMillis(5));
        Function<Request.Options, String> external = outbound();
        when(external.apply(any())).thenThrow(transientFailure()).thenThrow(transientFailure()).thenReturn("ok");

        assertCode(() -> gateway.execute(Operation.PRODUCT, deadline(), external), ErrorCode.CBS_CIRCUIT_OPEN);
        verify(external, times(2)).apply(any());
        assertThat(circuits.circuitBreaker(BACKEND).getMetrics().getNumberOfNotPermittedCalls()).isEqualTo(1);
        assertThat(meters.get("cbs.retries").tag("operation", "PRODUCT").counter().count()).isEqualTo(1);
        assertThat(meters.get("cbs.attempt.duration").tag("operation", "PRODUCT")
                .tag("outcome", "CBS_UNAVAILABLE").timer().count()).isEqualTo(2);

        CircuitBreaker circuit = circuits.circuitBreaker(BACKEND);
        circuit.transitionToHalfOpenState();
        for (int index = 0; index < 2; index++) {
            assertThat(gateway.execute(Operation.PRODUCT, deadline(), external)).isEqualTo("ok");
        }
        assertThat(circuit.getState().name()).isEqualTo("CLOSED");
    }

    @Test
    void bulkheadRejectsConcurrentCallAndIsReleasedOnCompletion() throws Exception {
        FineractGatewayService gateway = gateway(20, Duration.ofMillis(5));
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Function<Request.Options, String> rejected = outbound();

        CompletableFuture<String> first = CompletableFuture.supplyAsync(() ->
                gateway.execute(Operation.PRODUCT, deadline(), options -> {
                    started.countDown();
                    waitFor(release);
                    return "ok";
                }));
        try {
            assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
            assertCode(() -> gateway.execute(Operation.PRODUCT, deadline(), rejected), ErrorCode.CBS_UNAVAILABLE);
            verifyNoInteractions(rejected);
        } finally {
            release.countDown();
        }
        assertThat(first.get(2, TimeUnit.SECONDS)).isEqualTo("ok");
        String second = gateway.execute(Operation.PRODUCT, deadline(), options -> "ok");
        assertThat(second).isEqualTo("ok");
    }

    @Test
    void timeoutInterruptsWorkerWithoutReleasingItsPermitPrematurely() throws Exception {
        FineractGatewayService gateway = gateway(20, Duration.ofMillis(5));
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<String> call = CompletableFuture.supplyAsync(() -> gateway.execute(Operation.PRODUCT,
                new LoanRequestDeadlineService(Duration.ofMillis(400)), options -> {
                    started.countDown();
                    try {
                        release.await();
                    } catch (InterruptedException failure) {
                        interrupted.countDown();
                        waitFor(release);
                    }
                    return "late";
                }));
        try {
            assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> call.get(2, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(LoanException.class)
                    .hasRootCauseMessage(ErrorCode.CBS_TIMEOUT.getMessage());
            assertThat(interrupted.await(2, TimeUnit.SECONDS)).isTrue();
            assertCode(() -> gateway.execute(Operation.PRODUCT, deadline(), options -> "unexpected"), ErrorCode.CBS_UNAVAILABLE);
        } finally {
            release.countDown();
        }
        await().atMost(Duration.ofSeconds(2)).until(() ->
                bulkheads.bulkhead(BACKEND).getMetrics().getAvailableConcurrentCalls() == 1);
    }

    @Test
    void skipsBackoffAndRetryWhenTheDelayCannotFitTheDeadline() {
        FineractGatewayService gateway = gateway(20, Duration.ofSeconds(5));
        Function<Request.Options, String> external = outbound();
        when(external.apply(any())).thenThrow(transientFailure());
        LoanRequestDeadlineService budget = new LoanRequestDeadlineService(Duration.ofSeconds(2));

        assertCode(() -> gateway.execute(Operation.BUSINESS_DATE, budget, external), ErrorCode.CBS_TIMEOUT);
        assertThat(budget.remainingNanos()).isPositive();
        verify(external, times(1)).apply(any());
    }

    private FineractGatewayService gateway(int callsPerMinute, Duration backoff) {
        FineractHttpProperties http =
                new FineractHttpProperties(Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofMillis(500), 5, 5);
        FineractRetryProperties retry = new FineractRetryProperties(3, backoff, backoff, 0);
        FineractProperties config = new FineractProperties(URI.create("https://localhost"), "test", "test", "test", false, http, retry,
                new FineractSslProperties(null, null));
        RateLimiterRegistry rates = RateLimiterRegistry.of(RateLimiterConfig.custom().limitForPeriod(callsPerMinute)
                .limitRefreshPeriod(Duration.ofMinutes(1)).timeoutDuration(Duration.ZERO).build());
        return new FineractGatewayService(config, circuits, rates, bulkheads, meters);
    }

    private LoanRequestDeadlineService deadline() {
        return new LoanRequestDeadlineService(Duration.ofSeconds(5));
    }

    @SuppressWarnings("unchecked")
    private Function<Request.Options, String> outbound() {
        return mock(Function.class);
    }

    private FineractException transientFailure() {
        return new FineractException(ErrorCode.CBS_UNAVAILABLE, true, 503);
    }

    private void assertCode(Runnable call, ErrorCode code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(LoanException.class,
                failure -> assertThat(failure.getCode()).isEqualTo(code));
    }

    private void waitFor(CountDownLatch latch) {
        try {
            assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(failure);
        }
    }
}
