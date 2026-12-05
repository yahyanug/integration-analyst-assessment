package com.iaa.service;

import com.iaa.exception.ErrorCode;
import com.iaa.exception.LoanException;
import java.time.Duration;

public final class LoanRequestDeadlineService {
    private final long expiresAt;

    public LoanRequestDeadlineService(Duration duration) {
        expiresAt = System.nanoTime() + duration.toNanos();
    }

    public long remainingNanos() {
        long remaining = expiresAt - System.nanoTime();
        if (remaining <= 0 || Thread.currentThread().isInterrupted()) {
            throw new LoanException(ErrorCode.CBS_TIMEOUT);
        }
        return remaining;
    }
}
