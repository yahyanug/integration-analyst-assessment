package com.iaa.mapper;

import com.iaa.domain.LoanProduct;
import com.iaa.dto.LoanScheduleData;
import com.iaa.dto.RepaymentInstallment;
import com.iaa.dto.fineract.FineractProduct;
import com.iaa.dto.fineract.FineractSchedule;
import com.iaa.dto.fineract.FineractScheduleRequest;
import com.iaa.support.FineractFixtures;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import static org.assertj.core.api.Assertions.assertThat;

class LoanMapperTest {
    private final LoanMapper mapper = Mappers.getMapper(LoanMapper.class);

    @Test
    void mapsProductOptionsAndBuildsTheExactReadOnlySchedulePayload() {
        FineractProduct source = FineractFixtures.read("product.json", FineractProduct.class);

        LoanProduct product = mapper.toProduct(source);
        FineractScheduleRequest result = mapper.toScheduleRequest(FineractFixtures.request(), product, FineractFixtures.BUSINESS_DATE);

        assertThat(product.getCurrency()).isEqualTo("IDR");
        assertThat(product.getDecimalPlaces()).isEqualTo(2);
        assertThat(result).usingRecursiveComparison().withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                .isEqualTo(FineractFixtures.read("schedule-request.json", FineractScheduleRequest.class));
    }

    @Test
    void preservesCbsAmountsAndFinalRoundingWhenMappingTheResponse() {
        FineractSchedule schedule = FineractFixtures.read("schedule.json", FineractSchedule.class);
        LoanProduct product = mapper.toProduct(FineractFixtures.read("product.json", FineractProduct.class));
        List<RepaymentInstallment> rows = schedule.getPeriods().subList(1, 13).stream().map(mapper::toInstallment).toList();

        LoanScheduleData data = mapper.toData(FineractFixtures.request(), product, schedule, rows.getFirst().getInstallmentAmount(), rows);

        assertThat(data.getLoanAmount()).isEqualTo(schedule.getTotalPrincipalExpected());
        assertThat(data.getTotalRepayment()).isEqualTo(schedule.getTotalRepaymentExpected());
        assertThat(data.getMonthlyInstallment()).isEqualByComparingTo("444243.94");
        assertThat(data.getRepaymentSchedule().getLast().getInstallmentAmount()).isEqualByComparingTo("444243.99");
        assertThat(data.getRepaymentSchedule().getLast().getRemainingPrincipal()).isZero();
    }

    @Test
    void missingUpstreamFieldsStayMissingForTheValidator() {
        assertThat(mapper.toProduct(null)).isNull();
        assertThat(mapper.toInstallment(null)).isNull();
        assertThat(mapper.toProduct(new FineractProduct()).getRepaymentFrequencyType()).isNull();
    }
}
