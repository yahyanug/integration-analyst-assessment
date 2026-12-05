package com.iaa.feign;

import com.iaa.exception.ErrorCode;
import com.iaa.exception.LoanException;
import feign.Request;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.hc.core5.concurrent.Cancellable;

public final class FineractRequestOptions extends Request.Options {
    private static final Cancellable CANCELLED = () -> false;

    private final long expiresAt;
    private final AtomicReference<Cancellable> request = new AtomicReference<>();
    private int upstreamStatus;

    public FineractRequestOptions(Duration connectTimeout, Duration readTimeout, long expiresAt) {
        super(connectTimeout, readTimeout, false);
        this.expiresAt = expiresAt;
    }

    void attach(Cancellable exchange) {
        if (!request.compareAndSet(null, exchange)) {
            throw new LoanException(ErrorCode.CBS_TIMEOUT);
        }
    }

    long remainingMillis() {
        long remaining = TimeUnit.NANOSECONDS.toMillis(expiresAt - System.nanoTime());
        if (remaining <= 0 || isCancelled() || Thread.currentThread().isInterrupted()) {
            throw new LoanException(ErrorCode.CBS_TIMEOUT);
        }
        return remaining;
    }

    public boolean isCancelled() {
        return request.get() == CANCELLED;
    }

    void recordUpstreamStatus(int status) {
        upstreamStatus = status;
    }

    public int upstreamStatus() {
        return upstreamStatus;
    }

    public void cancel() {
        Cancellable exchange = request.getAndSet(CANCELLED);
        if (exchange != null && exchange != CANCELLED) {
            exchange.cancel();
        }
    }
}
