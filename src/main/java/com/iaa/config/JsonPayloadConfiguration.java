package com.iaa.config;

import com.iaa.dto.fineract.FineractSchedulePeriod;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.exc.StreamConstraintsException;
import tools.jackson.databind.BeanDescription;
import tools.jackson.databind.DeserializationConfig;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.deser.ValueDeserializerModifier;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.type.CollectionType;

@Configuration(proxyBeanMethods = false)
public class JsonPayloadConfiguration {
    @Bean
    SimpleModule lendingPayloadLimits(LoanProperties properties) {
        int maxPrecision = properties.getMaxNumericPrecision();
        int maxExponent = properties.getMaxNumericExponent();
        int maxScheduleRows = properties.getMaxRepaymentPeriods() + 1;

        return new SimpleModule("LendingPayloadLimits")
                .addDeserializer(BigDecimal.class, new ValueDeserializer<BigDecimal>() {
                    @Override
                    public BigDecimal deserialize(JsonParser parser, DeserializationContext context) {
                        if (!parser.currentToken().isNumeric()) {
                            return context.reportInputMismatch(BigDecimal.class, "Expected a decimal JSON number");
                        }
                        checkDecimal(parser, maxPrecision, maxExponent);
                        return parser.getDecimalValue();
                    }
                })
                .setDeserializerModifier(new ValueDeserializerModifier() {
                    @Override
                    public ValueDeserializer<?> modifyCollectionDeserializer(DeserializationConfig config, CollectionType type,
                                                                             BeanDescription.Supplier description,
                                                                             ValueDeserializer<?> deserializer) {
                        if (type.getContentType().hasRawClass(FineractSchedulePeriod.class)
                                && (type.hasRawClass(ArrayList.class) || type.hasRawClass(List.class))) {
                            return schedulePeriods(maxScheduleRows);
                        }
                        return deserializer;
                    }
                });
    }

    private static void checkDecimal(JsonParser parser, int maxPrecision, int maxExponent) {
        char[] number = parser.getStringCharacters();
        int start = parser.getStringOffset();
        int end = start + parser.getStringLength();
        int precision = 0;
        for (int index = start; index < end; index++) {
            char character = number[index];
            if (character == 'e' || character == 'E') {
                checkExponent(number, index + 1, end, maxExponent);
                return;
            }
            if (character >= '0' && character <= '9' && (character != '0' || precision > 0)) {
                if (++precision > maxPrecision) {
                    throw new StreamConstraintsException("Decimal precision exceeds the configured limit");
                }
            }
        }
    }

    private static void checkExponent(char[] number, int index, int end, int limit) {
        if (index < end && (number[index] == '+' || number[index] == '-')) {
            index++;
        }
        int magnitude = 0;
        for (; index < end; index++) {
            magnitude = magnitude * 10 + number[index] - '0';
            if (magnitude > limit) {
                throw new StreamConstraintsException("Decimal exponent exceeds the configured limit");
            }
        }
    }

    private static ValueDeserializer<List<FineractSchedulePeriod>> schedulePeriods(int maxRows) {
        return new ValueDeserializer<>() {
            @Override
            public List<FineractSchedulePeriod> deserialize(JsonParser parser, DeserializationContext context) {
                if (!parser.hasToken(JsonToken.START_ARRAY)) {
                    return context.reportInputMismatch(List.class, "Expected an array of repayment schedule periods");
                }
                List<FineractSchedulePeriod> periods = new ArrayList<>();
                JsonToken token;
                while ((token = parser.nextToken()) != JsonToken.END_ARRAY) {
                    if (token == null) {
                        return context.reportInputMismatch(List.class, "Incomplete repayment schedule");
                    }
                    if (periods.size() == maxRows) {
                        throw new StreamConstraintsException("Repayment schedule exceeds the configured entry limit");
                    }
                    periods.add(token == JsonToken.VALUE_NULL ? null : context.readValue(parser, FineractSchedulePeriod.class));
                }
                return periods;
            }
        };
    }
}
