package com.iaa.dto.fineract;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@JsonIgnoreProperties(ignoreUnknown = true)
@Data
@AllArgsConstructor
@NoArgsConstructor
public class FineractSchedule {
    private FineractCurrency currency;
    private Integer loanTermInDays;
    private BigDecimal totalPrincipalExpected;
    private BigDecimal totalInterestCharged;
    private BigDecimal totalFeeChargesCharged;
    private BigDecimal totalPenaltyChargesCharged;
    private BigDecimal totalRepaymentExpected;
    private List<FineractSchedulePeriod> periods;
}
