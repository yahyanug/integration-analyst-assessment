package com.iaa.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.Value;

@Value
public class LoanProduct {
    Long id;
    String name;
    String status;
    LocalDate startDate;
    LocalDate closeDate;
    String currency;
    Integer decimalPlaces;
    BigDecimal minPrincipal;
    BigDecimal maxPrincipal;
    Integer minNumberOfRepayments;
    Integer maxNumberOfRepayments;
    Integer repaymentEvery;
    Integer repaymentFrequencyType;
    BigDecimal interestRatePerPeriod;
    Integer interestRateFrequencyType;
    BigDecimal annualInterestRate;
    Integer amortizationType;
    Integer interestType;
    Integer interestCalculationPeriodType;
    String transactionProcessingStrategyCode;
    Boolean multiDisburseLoan;
    Boolean useBorrowerCycle;
    Boolean enableDownPayment;
    Boolean isLinkedToFloatingInterestRates;
    Boolean isInterestRecalculationEnabled;
}
