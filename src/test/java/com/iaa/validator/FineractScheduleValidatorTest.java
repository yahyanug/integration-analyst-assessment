package com.iaa.validator;

import com.iaa.domain.LoanProduct;
import com.iaa.dto.fineract.FineractProduct;
import com.iaa.dto.fineract.FineractSchedule;
import com.iaa.dto.fineract.FineractSchedulePeriod;
import com.iaa.exception.FineractException;
import com.iaa.exception.FineractException.Kind;
import com.iaa.mapper.LoanMapper;
import com.iaa.support.FineractFixtures;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mapstruct.factory.Mappers;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FineractScheduleValidatorTest {
    private final FineractScheduleValidator validator = new FineractScheduleValidator();
    private final LoanProduct product = Mappers.getMapper(LoanMapper.class)
            .toProduct(FineractFixtures.read("product.json", FineractProduct.class));

    @Test
    void reconcilesUpfrontAndRecurringFeesAndPenaltiesWithoutChangingCbsAmounts() {
        FineractSchedule schedule = sample();
        FineractSchedulePeriod disbursement = schedule.getPeriods().getFirst();
        disbursement.setFeeChargesDue(new BigDecimal("3.10"));
        disbursement.setTotalDueForPeriod(new BigDecimal("3.10"));
        FineractSchedulePeriod first = schedule.getPeriods().get(1);
        first.setFeeChargesDue(new BigDecimal("0.12"));
        first.setPenaltyChargesDue(new BigDecimal("0.05"));
        first.setTotalDueForPeriod(first.getTotalDueForPeriod().add(new BigDecimal("0.17")));
        schedule.setTotalFeeChargesCharged(new BigDecimal("3.22"));
        schedule.setTotalPenaltyChargesCharged(new BigDecimal("0.05"));
        schedule.setTotalRepaymentExpected(schedule.getTotalRepaymentExpected().add(new BigDecimal("3.27")));

        List<FineractSchedulePeriod> rows = validate(schedule);

        assertThat(rows).hasSize(12).doesNotContain(disbursement);
        assertThat(rows.getFirst()).isSameAs(first);
        assertThat(rows.getLast().getTotalDueForPeriod()).isEqualByComparingTo("444243.99");
        assertThat(rows.getLast().getPrincipalLoanBalanceOutstanding()).isZero();
    }

    @Test
    void acceptsExactlyTheRepaymentPeriodsWhenNoDisbursementRowWasReturned() {
        FineractSchedule schedule = sample();
        schedule.setPeriods(new ArrayList<>(schedule.getPeriods().subList(1, 13)));

        assertThat(validate(schedule)).extracting(FineractSchedulePeriod::getPeriod)
                .containsExactly(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidSchedules")
    void rejectsInconsistentCbsSchedules(String scenario, Consumer<FineractSchedule> mutation) {
        FineractSchedule schedule = sample();
        mutation.accept(schedule);

        assertThatThrownBy(() -> validate(schedule))
                .isInstanceOfSatisfying(FineractException.class, error -> assertThat(error.getKind()).isEqualTo(Kind.MALFORMED_RESPONSE));
    }

    private static Stream<Arguments> invalidSchedules() {
        return Stream.of(
                invalid("wrong currency", s -> s.getCurrency().setCode("USD")),
                invalid("principal differs from requested amount", s -> s.setTotalPrincipalExpected(BigDecimal.ONE)),
                invalid("too few rows", s -> s.getPeriods().removeLast()),
                invalid("second disbursement", s -> s.getPeriods().set(3, s.getPeriods().getFirst())),
                invalid("descending due dates", s -> s.getPeriods().get(3).setDueDate(s.getPeriods().get(1).getDueDate())),
                invalid("negative row interest", s -> s.getPeriods().get(1).setInterestDue(BigDecimal.ONE.negate())),
                invalid("incorrect outstanding balance", s -> s.getPeriods().get(1).setPrincipalLoanBalanceOutstanding(BigDecimal.ZERO)),
                invalid("incorrect installment total", s -> s.getPeriods().get(1).setTotalDueForPeriod(BigDecimal.ONE)),
                invalid("interest summary mismatch", s -> s.setTotalInterestCharged(BigDecimal.ZERO)),
                invalid("fee summary mismatch", s -> s.setTotalFeeChargesCharged(BigDecimal.ONE)),
                invalid("penalty summary mismatch", s -> s.setTotalPenaltyChargesCharged(BigDecimal.ONE)),
                invalid("repayment summary mismatch", s -> s.setTotalRepaymentExpected(BigDecimal.ONE)));
    }

    private static Arguments invalid(String scenario, Consumer<FineractSchedule> mutation) {
        return Arguments.of(scenario, mutation);
    }

    private FineractSchedule sample() {
        FineractSchedule s = FineractFixtures.read("schedule.json", FineractSchedule.class);
        s.setPeriods(new ArrayList<>(s.getPeriods()));
        return s;
    }

    private List<FineractSchedulePeriod> validate(FineractSchedule schedule) {
        return validator.installments(schedule, FineractFixtures.request(), product, FineractFixtures.BUSINESS_DATE);
    }
}
