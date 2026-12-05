package com.iaa.exception;

import lombok.Getter;

@Getter
public final class FineractException extends LoanException {
    private final boolean retryable;
    private final int upstreamStatus;

    public FineractException(ErrorCode code, boolean retryable, int upstreamStatus) {
        super(code);
        this.retryable = retryable;
        this.upstreamStatus = upstreamStatus;
    }
}
