package com.iaa.service;

import com.iaa.exception.ErrorCode;
import com.iaa.exception.FineractException;
import com.iaa.exception.FineractException.Kind;
import java.time.Duration;

public final class LoanRequestDeadlineService {
    private final long expiresAt;
    private int retriesUsed;

    public LoanRequestDeadlineService(Duration duration) {
        expiresAt = System.nanoTime() + duration.toNanos();
    }

    long expiresAt() {
        return expiresAt;
    }

    boolean isExpired() {
        return expiresAt - System.nanoTime() <= 0;
    }

    public long remainingNanos() {
        long remaining = expiresAt - System.nanoTime();
        if (Thread.currentThread().isInterrupted()) {
            throw new FineractException(ErrorCode.CBS_TIMEOUT, Kind.LOCAL, 0);
        }
        if (remaining <= 0) {
            throw new FineractException(ErrorCode.CBS_TIMEOUT, Kind.DEADLINE, 0);
        }
        return remaining;
    }

    // The service shares the retry budget across all CBS operations for one request.
    synchronized boolean tryReserveRetry(int maxRetries) {
        if (retriesUsed >= maxRetries) {
            return false;
        }
        retriesUsed++;
        return true;
    }
}
