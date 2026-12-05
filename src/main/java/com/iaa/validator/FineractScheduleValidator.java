package com.iaa.validator;

import com.iaa.domain.LoanProduct;
import com.iaa.dto.fineract.FineractSchedule;
import com.iaa.dto.fineract.FineractSchedulePeriod;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.iaa.dto.request.LoanRequest;
import org.springframework.stereotype.Component;
import static com.iaa.validator.LoanValidator.nonNegative;
import static com.iaa.validator.LoanValidator.requireCbs;

@Component
public class FineractScheduleValidator {

    public List<FineractSchedulePeriod> installments(FineractSchedule schedule, LoanRequest request,
                                                      LoanProduct product, LocalDate businessDate) {
        requireCbs(schedule != null && schedule.getCurrency() != null
                && product.getCurrency().equals(schedule.getCurrency().getCode())
                && Objects.equals(product.getDecimalPlaces(), schedule.getCurrency().getDecimalPlaces())
                && schedule.getLoanTermInDays() != null && schedule.getLoanTermInDays() > 0
                && equal(schedule.getTotalPrincipalExpected(), request.getAmount())
                && nonNegative(schedule.getTotalInterestCharged()) && nonNegative(schedule.getTotalFeeChargesCharged())
                && nonNegative(schedule.getTotalPenaltyChargesCharged()) && nonNegative(schedule.getTotalRepaymentExpected())
                && schedule.getPeriods() != null);

        List<FineractSchedulePeriod> periods = schedule.getPeriods();
        int tenor = request.getTenorMonths();
        requireCbs(periods.size() >= tenor && periods.size() <= (long) tenor + 1);
        List<FineractSchedulePeriod> repayments = new ArrayList<>(tenor);
        BigDecimal balance = request.getAmount();
        BigDecimal interest = BigDecimal.ZERO;
        BigDecimal fees = BigDecimal.ZERO;
        BigDecimal penalties = BigDecimal.ZERO;
        LocalDate previousDate = businessDate;

        for (int index = 0; index < periods.size(); index++) {
            FineractSchedulePeriod row = periods.get(index);
            requireCbs(row != null);
            if (row.getPeriod() == null || row.getPeriod() == 0) {
                requireCbs(index == 0 && businessDate.equals(row.getDueDate()) && equal(row.getPrincipalDisbursed(), balance)
                        && equal(row.getPrincipalLoanBalanceOutstanding(), balance)
                        && nonNegative(row.getFeeChargesDue()) && equal(row.getTotalDueForPeriod(), row.getFeeChargesDue())
                        && absentOrZero(row.getPrincipalDue()) && absentOrZero(row.getInterestDue())
                        && absentOrZero(row.getPenaltyChargesDue()));
                fees = row.getFeeChargesDue();
                continue;
            }
            requireCbs(row.getPeriod() == repayments.size() + 1 && row.getDueDate() != null
                    && !row.getDueDate().isBefore(previousDate) && absentOrZero(row.getPrincipalDisbursed())
                    && nonNegative(row.getPrincipalDue()) && nonNegative(row.getInterestDue())
                    && nonNegative(row.getFeeChargesDue()) && nonNegative(row.getPenaltyChargesDue()));
            balance = balance.subtract(row.getPrincipalDue());
            BigDecimal total = row.getPrincipalDue().add(row.getInterestDue()).add(row.getFeeChargesDue()).add(row.getPenaltyChargesDue());
            requireCbs(balance.signum() >= 0 && equal(row.getPrincipalLoanBalanceOutstanding(), balance)
                    && equal(row.getTotalDueForPeriod(), total));
            previousDate = row.getDueDate();
            interest = interest.add(row.getInterestDue());
            fees = fees.add(row.getFeeChargesDue());
            penalties = penalties.add(row.getPenaltyChargesDue());
            repayments.add(row);
        }
        BigDecimal expected = request.getAmount().add(interest).add(fees).add(penalties);
        requireCbs(repayments.size() == tenor && balance.signum() == 0
                && equal(schedule.getTotalInterestCharged(), interest) && equal(schedule.getTotalFeeChargesCharged(), fees)
                && equal(schedule.getTotalPenaltyChargesCharged(), penalties) && equal(schedule.getTotalRepaymentExpected(), expected));
        return List.copyOf(repayments);
    }

    private boolean absentOrZero(BigDecimal value) {
        return value == null || value.signum() == 0;
    }

    private boolean equal(BigDecimal value, BigDecimal expected) {
        return value != null && expected != null && value.compareTo(expected) == 0;
    }
}
