package com.iaa.validator;

import com.iaa.domain.LoanProduct;
import com.iaa.dto.fineract.FineractBusinessDate;
import com.iaa.dto.fineract.FineractClientData;
import com.iaa.dto.fineract.FineractCurrency;
import com.iaa.dto.request.LoanRequest;
import com.iaa.exception.ErrorCode;
import com.iaa.exception.FineractException;
import com.iaa.exception.FineractException.Kind;
import com.iaa.exception.LoanException;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
public class LoanValidator {
    private static final String ACTIVE_PRODUCT = "loanProduct.active";
    private static final String INACTIVE_PRODUCT = "loanProduct.inActive";
    private static final int MONTHS = 2;
    private static final int YEARS = 3;

    public FineractClientData customer(FineractClientData customer, long requestedId) {
        requireCbs(customer != null && Objects.equals(customer.getId(), requestedId) && customer.getActive() != null);
        if (!customer.getActive()) {
            throw new LoanException(ErrorCode.CUSTOMER_INACTIVE);
        }
        return customer;
    }

    public LoanProduct product(LoanProduct product, long requestedId) {
        requireCbs(product != null && Objects.equals(product.getId(), requestedId)
                && hasText(product.getName()) && hasText(product.getStatus()));
        requireCbs(ACTIVE_PRODUCT.equals(product.getStatus()) || INACTIVE_PRODUCT.equals(product.getStatus()));
        requireCbs(product.getStartDate() == null || product.getCloseDate() == null
                || !product.getCloseDate().isBefore(product.getStartDate()));
        requireCbs(hasText(product.getCurrency()) && product.getDecimalPlaces() != null && product.getDecimalPlaces() >= 0
                && product.getRepaymentEvery() != null && product.getRepaymentEvery() > 0
                && product.getRepaymentFrequencyType() != null && product.getMultiDisburseLoan() != null);
        if (!"IDR".equals(product.getCurrency()) || product.getRepaymentEvery() != 1 || product.getRepaymentFrequencyType() != MONTHS
                || product.getMultiDisburseLoan() || Boolean.TRUE.equals(product.getEnableDownPayment())
                || Boolean.TRUE.equals(product.getIsLinkedToFloatingInterestRates())
                || Boolean.TRUE.equals(product.getIsInterestRecalculationEnabled())
                || Boolean.TRUE.equals(product.getUseBorrowerCycle())) {
            throw new LoanException(ErrorCode.LOAN_PRODUCT_UNAVAILABLE);
        }
        requireCbs(positive(product.getMinPrincipal()) && positive(product.getMaxPrincipal())
                && product.getMaxPrincipal().compareTo(product.getMinPrincipal()) >= 0
                && product.getMinNumberOfRepayments() != null && product.getMinNumberOfRepayments() > 0
                && product.getMaxNumberOfRepayments() != null && product.getMaxNumberOfRepayments() >= product.getMinNumberOfRepayments()
                && nonNegative(product.getInterestRatePerPeriod()) && nonNegative(product.getAnnualInterestRate())
                && product.getInterestRateFrequencyType() != null && product.getAmortizationType() != null
                && product.getInterestType() != null && product.getInterestCalculationPeriodType() != null
                && hasText(product.getTransactionProcessingStrategyCode()));
        if ((product.getInterestRateFrequencyType() != MONTHS && product.getInterestRateFrequencyType() != YEARS)
                || !binaryOption(product.getAmortizationType()) || !binaryOption(product.getInterestType())
                || !binaryOption(product.getInterestCalculationPeriodType())) {
            throw new LoanException(ErrorCode.LOAN_PRODUCT_UNAVAILABLE);
        }
        return product;
    }

    public void productCurrency(FineractCurrency currency) {
        Integer multiple = currency.getInMultiplesOf();
        if (multiple != null) {
            requireCbs(multiple >= 0);
            // Fineract Money rounds positive amounts in zero-decimal currencies configured with a multiple.
            if (currency.getDecimalPlaces() == 0 && multiple > 1) {
                throw new LoanException(ErrorCode.LOAN_PRODUCT_UNAVAILABLE);
            }
        }
    }

    public void repaymentPeriodLimit(int tenorMonths, int maxRepaymentPeriods) {
        if (tenorMonths > maxRepaymentPeriods) {
            throw new LoanException(ErrorCode.INVALID_LOAN_TENOR, "tenorMonths",
                    "Loan tenor exceeds the supported limit of " + maxRepaymentPeriods + " months");
        }
    }

    public void amountAndTenor(LoanRequest request, LoanProduct product) {
        BigDecimal amount = request.getAmount();
        if (amount.compareTo(product.getMinPrincipal()) < 0 || amount.compareTo(product.getMaxPrincipal()) > 0) {
            throw new LoanException(ErrorCode.INVALID_LOAN_AMOUNT, "amount", "Loan amount must be between "
                    + product.getMinPrincipal().toString() + " and " + product.getMaxPrincipal().toString());
        }
        if (amount.stripTrailingZeros().scale() > product.getDecimalPlaces()) {
            throw new LoanException(ErrorCode.INVALID_LOAN_AMOUNT, "amount",
                    "Loan amount allows at most " + product.getDecimalPlaces() + " decimal places");
        }
        int tenor = request.getTenorMonths();
        if (tenor < product.getMinNumberOfRepayments() || tenor > product.getMaxNumberOfRepayments()) {
            throw new LoanException(ErrorCode.INVALID_LOAN_TENOR, "tenorMonths", "Loan tenor must be between "
                    + product.getMinNumberOfRepayments() + " and " + product.getMaxNumberOfRepayments() + " months");
        }
    }

    public LocalDate businessDate(List<FineractBusinessDate> dates) {
        requireCbs(dates != null);
        List<FineractBusinessDate> selected = dates.stream().filter(Objects::nonNull)
                .filter(date -> "BUSINESS_DATE".equals(date.getType())).toList();
        requireCbs(selected.size() == 1);
        JsonNode date = selected.getFirst().getDate();
        requireCbs(date != null && date.isArray() && date.size() == 3);
        for (JsonNode part : date) {
            requireCbs(part.isIntegralNumber() && part.canConvertToInt());
        }
        int year = date.get(0).intValue();
        requireCbs(year >= 1 && year <= 9999);
        try {
            return LocalDate.of(year, date.get(1).intValue(), date.get(2).intValue());
        } catch (DateTimeException failure) {
            throw new FineractException(ErrorCode.CBS_INTEGRATION_ERROR, Kind.MALFORMED_RESPONSE, 0);
        }
    }

    public void availability(LoanProduct product, LocalDate businessDate) {
        if (!ACTIVE_PRODUCT.equals(product.getStatus())
                || (product.getStartDate() != null && businessDate.isBefore(product.getStartDate()))
                || (product.getCloseDate() != null && businessDate.isAfter(product.getCloseDate()))) {
            throw new LoanException(ErrorCode.LOAN_PRODUCT_UNAVAILABLE);
        }
    }

    static boolean nonNegative(BigDecimal number) {
        return number != null && number.signum() >= 0;
    }

    private boolean positive(BigDecimal number) {
        return number != null && number.signum() > 0;
    }

    private boolean hasText(String text) {
        return text != null && !text.isBlank();
    }

    private boolean binaryOption(int option) {
        return option == 0 || option == 1;
    }

    static void requireCbs(boolean valid) {
        if (!valid) {
            throw new FineractException(ErrorCode.CBS_INTEGRATION_ERROR, Kind.MALFORMED_RESPONSE, 0);
        }
    }
}
