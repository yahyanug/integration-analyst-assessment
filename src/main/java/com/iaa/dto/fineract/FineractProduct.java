package com.iaa.dto.fineract;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@JsonIgnoreProperties(ignoreUnknown = true)
@Data
@AllArgsConstructor
@NoArgsConstructor
public class FineractProduct {
    private Long id;
    private String name;
    private String status;
    private LocalDate startDate;
    private LocalDate closeDate;
    private FineractCurrency currency;
    private BigDecimal minPrincipal;
    private BigDecimal maxPrincipal;
    private Integer minNumberOfRepayments;
    private Integer maxNumberOfRepayments;
    private Integer repaymentEvery;
    private FineractOption repaymentFrequencyType;
    private BigDecimal interestRatePerPeriod;
    private FineractOption interestRateFrequencyType;
    private BigDecimal annualInterestRate;
    private FineractOption amortizationType;
    private FineractOption interestType;
    private FineractOption interestCalculationPeriodType;
    private String transactionProcessingStrategyCode;
    private Boolean multiDisburseLoan;
    private Boolean useBorrowerCycle;
    private Boolean enableDownPayment;

    @JsonAlias("linkedToFloatingInterestRates")
    private Boolean isLinkedToFloatingInterestRates;

    @JsonAlias("interestRecalculationEnabled")
    private Boolean isInterestRecalculationEnabled;
}
