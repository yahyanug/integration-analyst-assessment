package com.iaa.support;

import com.iaa.dto.request.LoanRequest;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Objects;
import tools.jackson.databind.json.JsonMapper;

public final class FineractFixtures {
    public static final LocalDate BUSINESS_DATE = LocalDate.of(2026, 12, 4);
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private FineractFixtures() {
    }

    public static LoanRequest request() {
        return new LoanRequest(1L, 1L, new BigDecimal("5000000.00"), 12);
    }

    public static String json(String name) {
        try (InputStream stream = Objects.requireNonNull(FineractFixtures.class.getResourceAsStream("/fineract/" + name), name)) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    public static <T> T read(String name, Class<T> type) {
        return MAPPER.readValue(json(name), type);
    }
}
