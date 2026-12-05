package com.iaa.feign;

import com.iaa.dto.fineract.FineractBusinessDate;
import com.iaa.dto.fineract.FineractClientData;
import com.iaa.dto.fineract.FineractProduct;
import com.iaa.dto.fineract.FineractSchedule;
import com.iaa.dto.fineract.FineractScheduleRequest;
import feign.Request;
import java.util.List;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

@FeignClient(name = "fineract", url = "${integration.fineract.base-url}", configuration = FineractFeignConfiguration.class)
public interface FineractClient {
    @GetMapping("/clients/{clientId}")
    FineractClientData customer(@PathVariable long clientId, Request.Options timeouts);

    @GetMapping("/loanproducts/{productId}")
    FineractProduct product(@PathVariable long productId, Request.Options timeouts);

    @GetMapping("/businessdate")
    List<FineractBusinessDate> businessDates(Request.Options timeouts);

    @PostMapping(value = "/loans?command=calculateLoanSchedule", consumes = MediaType.APPLICATION_JSON_VALUE)
    FineractSchedule calculateSchedule(@RequestBody FineractScheduleRequest request, Request.Options timeouts);
}
