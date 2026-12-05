package com.iaa.validator;

import com.iaa.domain.LoanProduct;
import com.iaa.dto.fineract.FineractBusinessDate;
import com.iaa.dto.fineract.FineractClientData;
import com.iaa.dto.fineract.FineractCurrency;
import com.iaa.dto.fineract.FineractProduct;
import com.iaa.dto.request.LoanRequest;
import com.iaa.exception.ErrorCode;
import com.iaa.exception.FineractException;
import com.iaa.exception.LoanException;
import com.iaa.mapper.LoanMapper;
import com.iaa.support.FineractFixtures;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mapstruct.factory.Mappers;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LoanValidatorTest {
    private final LoanValidator validator = new LoanValidator();

    @ParameterizedTest
    @CsvSource({"1000000.00,3", "20000000.000,24"})
    void acceptsInclusiveLimitAndInsignificantTrailingZeros(String amount, int tenor) {
        LoanRequest request = new LoanRequest(1L, 1L, new BigDecimal(amount), tenor);
        assertThatCode(() -> validator.amountAndTenor(request, product())).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @CsvSource({"2026-12-04", "2027-01-04"})
    void acceptsInclusiveStartAndCloseDate(String day) {
        assertThatCode(() -> validator.availability(product(), LocalDate.parse(day))).doesNotThrowAnyException();
    }


    @Test
    void distinguishesAnInactiveClientFromAMalformedClientRecord() {
        FineractClientData client = FineractFixtures.read("client.json", FineractClientData.class);

        assertThat(validator.customer(client, 1)).isSameAs(client);
        assertRejected(() -> validator.customer(client, 2), ErrorCode.CBS_INTEGRATION_ERROR);
        client.setActive(null);
        assertRejected(() -> validator.customer(client, 1), ErrorCode.CBS_INTEGRATION_ERROR);
        client.setActive(false);
        assertRejected(() -> validator.customer(client, 1), ErrorCode.CUSTOMER_INACTIVE);
        assertRejected(() -> validator.customer(null, 1), ErrorCode.CBS_INTEGRATION_ERROR);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("productConfigurations")
    void distinguishesUnsupportedAndMalformedCbsProducts(String description, Consumer<FineractProduct> change, ErrorCode expected) {
        FineractProduct source = FineractFixtures.read("product.json", FineractProduct.class);
        LoanMapper mapper = Mappers.getMapper(LoanMapper.class);
        change.accept(source);

        assertRejected(() -> validator.product(mapper.toProduct(source), 1), expected);
    }

    private static Stream<Arguments> productConfigurations() {
        return Stream.of(
                configuration("different product identity", p -> p.setId(2L), true),
                configuration("unknown status", p -> p.setStatus("unknown"), true),
                configuration("missing currency", p -> p.setCurrency(null), true),
                configuration("weekly installment", p -> p.getRepaymentFrequencyType().setId(1), false),
                configuration("down payment", p -> p.setEnableDownPayment(true), false),
                configuration("inverted principal bounds", p -> p.setMaxPrincipal(BigDecimal.ONE), true),
                configuration("inverted tenor bounds", p -> p.setMaxNumberOfRepayments(1), true),
                configuration("unsupported interest frequency", p -> p.getInterestRateFrequencyType().setId(1), false));
    }

    private static Arguments configuration(String name, Consumer<FineractProduct> change, boolean malformed) {
        return Arguments.of(name, change, malformed ? ErrorCode.CBS_INTEGRATION_ERROR : ErrorCode.LOAN_PRODUCT_UNAVAILABLE);
    }

    @Test
    void rejectsOnlyUnsupportedOrMalformedCurrencyMultiples() {
        assertThatCode(() -> validator.productCurrency(new FineractCurrency("IDR", 0, null))).doesNotThrowAnyException();
        assertThatCode(() -> validator.productCurrency(new FineractCurrency("IDR", 0, 1))).doesNotThrowAnyException();
        assertThatCode(() -> validator.productCurrency(new FineractCurrency("IDR", 2, 5))).doesNotThrowAnyException();
        assertRejected(() -> validator.productCurrency(new FineractCurrency("IDR", 2, -1)), ErrorCode.CBS_INTEGRATION_ERROR);
        assertRejected(() -> validator.productCurrency(new FineractCurrency("IDR", 0, 5)), ErrorCode.LOAN_PRODUCT_UNAVAILABLE);
    }

    @Test
    void rejectsInactiveOrNotYetAvailableProductsOnTheCbsDay() {
        LoanMapper mapper = Mappers.getMapper(LoanMapper.class);
        FineractProduct source = FineractFixtures.read("product.json", FineractProduct.class);
        source.setStatus("loanProduct.inActive");
        LoanProduct inactive = validator.product(mapper.toProduct(source), 1);

        assertRejected(() -> validator.availability(inactive, FineractFixtures.BUSINESS_DATE), ErrorCode.LOAN_PRODUCT_UNAVAILABLE);
        assertRejected(() -> validator.availability(product(), FineractFixtures.BUSINESS_DATE.minusDays(1)), ErrorCode.LOAN_PRODUCT_UNAVAILABLE);
    }

    @Test
    void selectsOnlyTheBusinessDateAndRejectsUnrepresentableYears() {
        JsonMapper json = JsonMapper.builder().build();
        FineractBusinessDate business = new FineractBusinessDate("BUSINESS_DATE", json.readTree("[2024,2,29]"));
        FineractBusinessDate cob = new FineractBusinessDate("COB_DATE", json.readTree("[2024,2,28]"));
        FineractBusinessDate impossible = new FineractBusinessDate("BUSINESS_DATE", json.readTree("[10000,1,1]"));
        FineractBusinessDate overflow = new FineractBusinessDate("BUSINESS_DATE", json.readTree("[2147483648,1,1]"));

        assertThat(validator.businessDate(List.of(cob, business))).isEqualTo(LocalDate.of(2024, 2, 29));
        assertRejected(() -> validator.businessDate(null), ErrorCode.CBS_INTEGRATION_ERROR);
        assertRejected(() -> validator.businessDate(List.of(impossible)), ErrorCode.CBS_INTEGRATION_ERROR);
        assertRejected(() -> validator.businessDate(List.of(overflow)), ErrorCode.CBS_INTEGRATION_ERROR);
    }

    private void assertRejected(Runnable callback, ErrorCode expected) {
        assertThatThrownBy(callback::run).isInstanceOfSatisfying(LoanException.class, failure -> {
            assertThat(failure.getCode()).isEqualTo(expected);
            if (expected == ErrorCode.CBS_INTEGRATION_ERROR) {
                assertThat(failure).isInstanceOf(FineractException.class);
            }
        });
    }

    private LoanProduct product() {
        return new LoanProduct(1L, "Personal Loan", "loanProduct.active", LocalDate.of(2026, 12, 4),
                LocalDate.of(2027, 1, 4), "IDR", 2, new BigDecimal("1000000"), new BigDecimal("20000000"),
                3, 24, 1, 2, new BigDecimal("12"), 3, new BigDecimal("12"), 1, 0, 1,
                "mifos-standard-strategy", false, false, false, false, false);
    }
}
