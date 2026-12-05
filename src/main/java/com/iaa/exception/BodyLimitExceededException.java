package com.iaa.exception;

import java.io.IOException;

public final class BodyLimitExceededException extends IOException {
    public BodyLimitExceededException() {
        super("HTTP body exceeds the configured size limit");
    }
}
