package com.iaa.mapper;

import com.iaa.domain.LoanProduct;
import com.iaa.dto.LoanScheduleData;
import com.iaa.dto.RepaymentInstallment;
import com.iaa.dto.fineract.FineractProduct;
import com.iaa.dto.fineract.FineractSchedule;
import com.iaa.dto.fineract.FineractSchedulePeriod;
import com.iaa.dto.fineract.FineractScheduleRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.iaa.dto.request.LoanRequest;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.ReportingPolicy;

@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface LoanMapper {
    @Mapping(target = "currency", source = "currency.code")
    @Mapping(target = "decimalPlaces", source = "currency.decimalPlaces")
    @Mapping(target = "repaymentFrequencyType", source = "repaymentFrequencyType.id")
    @Mapping(target = "interestRateFrequencyType", source = "interestRateFrequencyType.id")
    @Mapping(target = "amortizationType", source = "amortizationType.id")
    @Mapping(target = "interestType", source = "interestType.id")
    @Mapping(target = "interestCalculationPeriodType", source = "interestCalculationPeriodType.id")
    LoanProduct toProduct(FineractProduct product);

    @Mapping(target = "clientId", source = "request.customerId")
    @Mapping(target = "productId", source = "request.productId")
    @Mapping(target = "principal", source = "request.amount")
    @Mapping(target = "loanTermFrequency", source = "request.tenorMonths")
    @Mapping(target = "loanTermFrequencyType", source = "product.repaymentFrequencyType")
    @Mapping(target = "numberOfRepayments", source = "request.tenorMonths")
    @Mapping(target = "expectedDisbursementDate", source = "businessDate", dateFormat = "yyyy-MM-dd")
    @Mapping(target = "submittedOnDate", source = "businessDate", dateFormat = "yyyy-MM-dd")
    @Mapping(target = "loanType", constant = "individual")
    @Mapping(target = "dateFormat", constant = "yyyy-MM-dd")
    @Mapping(target = "locale", constant = "en_US")
    FineractScheduleRequest toScheduleRequest(LoanRequest request, LoanProduct product, LocalDate businessDate);

    @Mapping(target = "productName", source = "product.name")
    @Mapping(target = "currency", source = "product.currency")
    @Mapping(target = "loanAmount", source = "schedule.totalPrincipalExpected")
    @Mapping(target = "totalInterest", source = "schedule.totalInterestCharged")
    @Mapping(target = "totalFees", source = "schedule.totalFeeChargesCharged")
    @Mapping(target = "totalRepayment", source = "schedule.totalRepaymentExpected")
    LoanScheduleData toData(LoanRequest request, LoanProduct product, FineractSchedule schedule,
                            BigDecimal monthlyInstallment, List<RepaymentInstallment> repaymentSchedule);

    @Mapping(target = "installmentNumber", source = "period")
    @Mapping(target = "principal", source = "principalDue")
    @Mapping(target = "interest", source = "interestDue")
    @Mapping(target = "fees", source = "feeChargesDue")
    @Mapping(target = "penalties", source = "penaltyChargesDue")
    @Mapping(target = "installmentAmount", source = "totalDueForPeriod")
    @Mapping(target = "remainingPrincipal", source = "principalLoanBalanceOutstanding")
    RepaymentInstallment toInstallment(FineractSchedulePeriod period);
}
