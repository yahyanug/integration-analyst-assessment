package com.iaa.exception;

import lombok.Getter;

@Getter
public final class FineractException extends LoanException {
    @Getter
    public enum Kind {
        BUSINESS(false, false),
        AUTHENTICATION(false, false),
        INVALID_REQUEST(false, false),
        MALFORMED_RESPONSE(false, true),
        TRANSIENT(true, true),
        UPSTREAM_FAILURE(false, true),
        LOCAL(false, false),
        DEADLINE(false, false),
        INTEGRATION_CONFIGURATION(false, false);

        private final boolean retryable;
        private final boolean circuitFailure;

        Kind(boolean retryable, boolean circuitFailure) {
            this.retryable = retryable;
            this.circuitFailure = circuitFailure;
        }
    }

    private final Kind kind;
    private final int upstreamStatus;

    public FineractException(ErrorCode code, Kind kind, int upstreamStatus) {
        super(code);
        this.kind = kind;
        this.upstreamStatus = upstreamStatus;
    }

    public FineractException(ErrorCode code, Kind kind, int upstreamStatus, Throwable cause) {
        this(code, kind, upstreamStatus);
        initCause(cause);
    }

    public FineractException(ErrorCode code, boolean retryable, int upstreamStatus) {
        this(code, retryable ? Kind.TRANSIENT : nonRetryableKind(upstreamStatus), upstreamStatus);
    }

    public boolean isRetryable() {
        return kind.isRetryable();
    }

    public boolean isCircuitFailure() {
        return kind.isCircuitFailure();
    }

    private static Kind nonRetryableKind(int upstreamStatus) {
        return upstreamStatus >= 500 ? Kind.UPSTREAM_FAILURE : Kind.INVALID_REQUEST;
    }
}
