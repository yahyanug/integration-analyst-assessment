package com.iaa.dto;

import java.math.BigDecimal;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class LoanScheduleData {
    private Long productId;
    private String productName;
    private String currency;
    private BigDecimal loanAmount;
    private Integer tenorMonths;
    private Integer loanTermInDays;
    private BigDecimal annualInterestRate;
    private BigDecimal totalInterest;
    private BigDecimal totalFees;
    private BigDecimal totalRepayment;
    private BigDecimal monthlyInstallment;
    private List<RepaymentInstallment> repaymentSchedule;

}
