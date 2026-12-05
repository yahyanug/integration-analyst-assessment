package com.iaa.dto.fineract;

import java.math.BigDecimal;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class FineractScheduleRequest {
    private Long clientId;
    private Long productId;
    private BigDecimal principal;
    private Integer loanTermFrequency;
    private Integer loanTermFrequencyType;
    private Integer numberOfRepayments;
    private Integer repaymentEvery;
    private Integer repaymentFrequencyType;
    private BigDecimal interestRatePerPeriod;
    private Integer amortizationType;
    private Integer interestType;
    private Integer interestCalculationPeriodType;
    private String transactionProcessingStrategyCode;
    private String expectedDisbursementDate;
    private String submittedOnDate;
    private String loanType;
    private String dateFormat;
    private String locale;
}
