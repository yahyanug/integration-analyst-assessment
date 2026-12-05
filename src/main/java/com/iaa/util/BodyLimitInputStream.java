package com.iaa.util;

import com.iaa.exception.BodyLimitExceededException;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

public final class BodyLimitInputStream extends InputStream {
    private final InputStream input;
    private long remaining;
    private boolean exhausted;
    private boolean rejected;

    public BodyLimitInputStream(InputStream input, long limit) {
        if (limit < 0) {
            throw new IllegalArgumentException("Body size limit must be nonnegative");
        }
        this.input = Objects.requireNonNull(input);
        this.remaining = limit;
    }

    @Override
    public int read() throws IOException {
        if (exhausted) {
            return -1;
        }
        if (remaining == 0) {
            return probeEnd();
        }
        int value = input.read();
        if (value == -1) {
            exhausted = true;
        } else {
            remaining--;
        }
        return value;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        Objects.checkFromIndexSize(offset, length, buffer.length);
        if (length == 0) {
            return 0;
        }
        if (exhausted) {
            return -1;
        }
        if (remaining == 0) {
            return probeEnd();
        }
        int count = input.read(buffer, offset, (int) Math.min(length, remaining));
        if (count == -1) {
            exhausted = true;
        } else {
            remaining -= count;
        }
        return count;
    }

    @Override
    public long skip(long length) throws IOException {
        if (length <= 0 || exhausted) {
            return 0;
        }
        long skipped = input.skip(Math.min(length, remaining));
        remaining -= skipped;
        if (skipped < length && remaining == 0) {
            probeEnd();
        }
        return skipped;
    }

    @Override
    public int available() throws IOException {
        return exhausted || rejected ? 0 : (int) Math.min(input.available(), remaining);
    }

    @Override
    public void close() throws IOException {
        input.close();
    }

    private int probeEnd() throws IOException {
        if (rejected || input.read() != -1) {
            rejected = true;
            throw new BodyLimitExceededException();
        }
        exhausted = true;
        return -1;
    }
}
