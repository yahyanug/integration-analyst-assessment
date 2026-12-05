package com.iaa.service;

import com.iaa.config.LoanProperties;
import com.iaa.dto.fineract.FineractBusinessDate;
import com.iaa.dto.fineract.FineractClientData;
import com.iaa.dto.fineract.FineractProduct;
import com.iaa.dto.fineract.FineractSchedule;
import com.iaa.dto.fineract.FineractScheduleRequest;
import com.iaa.dto.response.LoanResponse;
import com.iaa.exception.ErrorCode;
import com.iaa.exception.LoanException;
import com.iaa.feign.FineractClient;
import com.iaa.mapper.LoanMapper;
import com.iaa.service.FineractGatewayService.Operation;
import com.iaa.support.FineractFixtures;
import com.iaa.validator.FineractScheduleValidator;
import com.iaa.validator.LoanValidator;
import feign.Request;
import java.time.Duration;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LoanServiceTest {
    @Mock
    private FineractClient client;
    @Mock
    private FineractGatewayService gateway;
    private final Request.Options options = new Request.Options(Duration.ofSeconds(1), Duration.ofSeconds(2), false);

    @Test
    void usesOneDeadlineAndCbsBusinessDateAcrossAllOperations() {
        when(gateway.execute(any(), any(), any())).thenAnswer(invocation -> {
            Function<Request.Options, Object> operation = invocation.getArgument(2);
            return operation.apply(options);
        });
        when(client.customer(1L, options)).thenReturn(FineractFixtures.read("client.json", FineractClientData.class));
        when(client.product(1L, options)).thenReturn(FineractFixtures.read("product.json", FineractProduct.class));
        when(client.businessDates(options)).thenReturn(List.of(FineractFixtures.read("business-date.json", FineractBusinessDate[].class)));
        when(client.calculateSchedule(any(), same(options))).thenReturn(FineractFixtures.read("schedule.json", FineractSchedule.class));

        LoanResponse response = service(600).calculateRepaymentSchedule(FineractFixtures.request());

        ArgumentCaptor<LoanRequestDeadlineService> deadline = ArgumentCaptor.forClass(LoanRequestDeadlineService.class);
        InOrder operations = inOrder(gateway);
        operations.verify(gateway).execute(eq(Operation.CUSTOMER), deadline.capture(), any());
        operations.verify(gateway).execute(eq(Operation.PRODUCT), same(deadline.getValue()), any());
        operations.verify(gateway).execute(eq(Operation.BUSINESS_DATE), same(deadline.getValue()), any());
        operations.verify(gateway).execute(eq(Operation.CALCULATE_SCHEDULE), same(deadline.getValue()), any());
        ArgumentCaptor<FineractScheduleRequest> payload = ArgumentCaptor.forClass(FineractScheduleRequest.class);
        InOrder calls = inOrder(client);
        calls.verify(client).customer(1L, options);
        calls.verify(client).product(1L, options);
        calls.verify(client).businessDates(options);
        calls.verify(client).calculateSchedule(payload.capture(), same(options));
        verifyNoMoreInteractions(client);
        assertThat(payload.getValue().getSubmittedOnDate()).isEqualTo("2026-12-04");
        assertThat(payload.getValue().getExpectedDisbursementDate()).isEqualTo("2026-12-04");
        assertThat(response.getCode()).isEqualTo("SUCCESS");
        assertThat(response.getData().getRepaymentSchedule()).hasSize(12);
    }

    @Test
    void rejectsAnExcessiveTenorBeforeStartingCbsWork() {
        assertThatThrownBy(() -> service(11).calculateRepaymentSchedule(FineractFixtures.request()))
                .isInstanceOfSatisfying(LoanException.class, error -> assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_LOAN_TENOR));

        verifyNoInteractions(gateway, client);
    }

    @Test
    void propagatesARejectedCustomerAndDoesNotContinueTheWorkflow() {
        LoanException rejection = new LoanException(ErrorCode.CUSTOMER_INACTIVE);
        when(gateway.execute(eq(Operation.CUSTOMER), any(), any())).thenThrow(rejection);

        assertThatThrownBy(() -> service(600).calculateRepaymentSchedule(FineractFixtures.request())).isSameAs(rejection);

        org.mockito.Mockito.verify(gateway).execute(eq(Operation.CUSTOMER), any(), any());
        verifyNoMoreInteractions(gateway);
        verifyNoInteractions(client);
    }

    private LoanService service(int periods) {
        return new LoanService(client, gateway, new LoanValidator(), new FineractScheduleValidator(),
                Mappers.getMapper(LoanMapper.class), new LoanProperties(Duration.ofSeconds(5), periods, 38, 100));
    }
}
