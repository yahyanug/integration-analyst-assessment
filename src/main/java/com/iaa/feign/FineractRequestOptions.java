package com.iaa.feign;

import com.iaa.exception.ErrorCode;
import com.iaa.exception.FineractException;
import com.iaa.exception.FineractException.Kind;
import feign.Request;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.hc.core5.concurrent.Cancellable;

public final class FineractRequestOptions extends Request.Options {
    private enum ExchangeState implements Cancellable {
        CANCELLED, COMPLETE;

        @Override
        public boolean cancel() {
            return false;
        }
    }

    private final long expiresAt;
    private final AtomicReference<Cancellable> request = new AtomicReference<>();
    private int upstreamStatus;
    private boolean connectTimeoutCapped;
    private boolean readTimeoutCapped;

    public FineractRequestOptions(Duration connectTimeout, Duration readTimeout, long expiresAt) {
        super(connectTimeout, readTimeout, false);
        this.expiresAt = expiresAt;
    }

    void attach(Cancellable exchange) {
        if (!request.compareAndSet(null, exchange)) {
            if (!isCancelled()) {
                throw new IllegalStateException("Fineract attempt already owns an HTTP exchange");
            }
            throw new FineractException(ErrorCode.CBS_TIMEOUT, isExpired() ? Kind.DEADLINE : Kind.LOCAL, 0);
        }
    }

    void detach(Cancellable exchange) {
        request.compareAndSet(exchange, ExchangeState.COMPLETE);
    }

    long remainingMillis() {
        if (Thread.currentThread().isInterrupted() || isCancelled()) {
            throw new FineractException(ErrorCode.CBS_TIMEOUT, isExpired() ? Kind.DEADLINE : Kind.LOCAL, upstreamStatus);
        }
        long remaining = TimeUnit.NANOSECONDS.toMillis(expiresAt - System.nanoTime());
        if (remaining <= 0) {
            throw new FineractException(ErrorCode.CBS_TIMEOUT, Kind.DEADLINE, upstreamStatus);
        }
        return remaining;
    }

    private boolean isExpired() {
        return expiresAt - System.nanoTime() <= 0;
    }

    void recordTimeoutCaps(boolean connectCapped, boolean readCapped) {
        connectTimeoutCapped = connectCapped;
        readTimeoutCapped = readCapped;
    }

    public boolean isConnectTimeoutCapped() {
        return connectTimeoutCapped;
    }

    public boolean isReadTimeoutCapped() {
        return readTimeoutCapped;
    }

    public boolean isCancelled() {
        return request.get() == ExchangeState.CANCELLED;
    }

    void recordUpstreamStatus(int status) {
        upstreamStatus = status;
    }

    public int upstreamStatus() {
        return upstreamStatus;
    }

    public void cancel() {
        Cancellable exchange = request.getAndSet(ExchangeState.CANCELLED);
        if (exchange != null && !(exchange instanceof ExchangeState)) {
            exchange.cancel();
        }
    }
}
