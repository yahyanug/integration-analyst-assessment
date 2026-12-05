package com.iaa.dto.fineract;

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
public class FineractSchedulePeriod {
    private Integer period;
    private LocalDate dueDate;
    private BigDecimal principalDisbursed;
    private BigDecimal principalDue;
    private BigDecimal interestDue;
    private BigDecimal feeChargesDue;
    private BigDecimal penaltyChargesDue;
    private BigDecimal totalDueForPeriod;
    private BigDecimal principalLoanBalanceOutstanding;
}
