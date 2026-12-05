package com.iaa.service;

import com.iaa.config.LoanProperties;
import com.iaa.domain.LoanProduct;
import com.iaa.dto.LoanScheduleData;
import com.iaa.dto.request.LoanRequest;
import com.iaa.dto.response.LoanResponse;
import com.iaa.dto.RepaymentInstallment;
import com.iaa.dto.fineract.FineractProduct;
import com.iaa.dto.fineract.FineractSchedule;
import com.iaa.dto.fineract.FineractScheduleRequest;
import com.iaa.feign.FineractClient;
import com.iaa.mapper.LoanMapper;
import com.iaa.service.FineractGatewayService.Operation;
import com.iaa.validator.FineractScheduleValidator;
import com.iaa.validator.LoanValidator;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class LoanService {

    private final FineractClient client;
    private final FineractGatewayService gateway;
    private final LoanValidator validator;
    private final FineractScheduleValidator scheduleValidator;
    private final LoanMapper mapper;
    private final LoanProperties properties;

    public LoanResponse calculateRepaymentSchedule(LoanRequest request) {
        LoanRequestDeadlineService deadline = new LoanRequestDeadlineService(properties.getRequestDeadline());
        validator.repaymentPeriodLimit(request.getTenorMonths(), properties.getMaxRepaymentPeriods());
        gateway.execute(Operation.CUSTOMER, deadline,
                options -> validator.customer(client.customer(request.getCustomerId(), options), request.getCustomerId()));
        LoanProduct product = gateway.execute(Operation.PRODUCT, deadline, options -> {
            FineractProduct response = client.product(request.getProductId(), options);
            LoanProduct validated = validator.product(mapper.toProduct(response), request.getProductId());
            validator.productCurrency(response.getCurrency());
            return validated;
        });
        validator.amountAndTenor(request, product);
        LocalDate businessDate = gateway.execute(Operation.BUSINESS_DATE, deadline,
                options -> validator.businessDate(client.businessDates(options)));
        validator.availability(product, businessDate);
        FineractScheduleRequest payload = mapper.toScheduleRequest(request, product, businessDate);

        LoanScheduleData result = gateway.execute(Operation.CALCULATE_SCHEDULE, deadline, options -> {
            FineractSchedule schedule = client.calculateSchedule(payload, options);
            List<RepaymentInstallment> repayments = scheduleValidator.installments(schedule, request, product, businessDate)
                    .stream().map(mapper::toInstallment).toList();
            return mapper.toData(request, product, schedule, repayments.getFirst().getInstallmentAmount(), repayments);
        });
        deadline.remainingNanos();
        log.atInfo().addKeyValue("code", "SUCCESS").log("Loan schedule completed");
        return new LoanResponse("SUCCESS", "Loan simulation calculated successfully", result);
    }
}
