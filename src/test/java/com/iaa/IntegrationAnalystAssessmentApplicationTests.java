package com.iaa;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.BasicCredentials;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.ratelimiter.RateLimiterRegistry;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlMatching;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"integration.fineract.username=test-user",
        "integration.fineract.password=test-password", "integration.fineract.tenant-id=test-tenant",
        "integration.fineract.allow-loopback-http=true", "integration.fineract.http.read-timeout=700ms",
        "integration.fineract.retry.initial-delay=10ms", "integration.fineract.retry.jitter=0",
        "loan.request-deadline=2s", "resilience4j.ratelimiter.instances.fineract.limit-for-period=500",
        "resilience4j.ratelimiter.instances.fineract.limit-refresh-period=100ms",
        "logging.structured.format.console="})
@AutoConfigureMockMvc
@TestPropertySource("classpath:/loan-contract.properties")
class IntegrationAnalystAssessmentApplicationTests {
    private static final String CLIENT = "/clients/1";
    private static final String PRODUCT = "/loanproducts/1";
    private static final String BUSINESS_DATE = "/businessdate";
    private static final String SCHEDULE = "/loans?command=calculateLoanSchedule";
    private static final String CORRELATION = "X-Correlation-ID";
    private static final String REQUEST = """
            {"customerId":1,"productId":1,"amount":5000000,"tenorMonths":12}
            """;

    private static final WireMockServer CBS = new WireMockServer(WireMockConfiguration.options().dynamicPort().gzipDisabled(true));

    static {
        CBS.start();
    }

    @DynamicPropertySource
    static void configureCbs(DynamicPropertyRegistry properties) {
        properties.add("integration.fineract.base-url", CBS::baseUrl);
    }

    @AfterAll
    static void stopCbs() {
        CBS.stop();
    }

    @Autowired
    private MockMvc mvc;
    @Autowired
    private CircuitBreakerRegistry circuits;
    @Autowired
    private RateLimiterRegistry rates;
    @Autowired
    private BulkheadRegistry bulkheads;

    @Value("${contract.loan.path}")
    private String loanPath;
    @Value("${contract.loan.success-message}")
    private String successMessage;
    @Value("${contract.loan.rejection-code}")
    private String rejectionCode;
    @Value("${contract.loan.rejection-message}")
    private String rejectionMessage;

    @BeforeEach
    void reset() {
        await().atMost(Duration.ofSeconds(3)).untilAsserted(() -> {
            assertThat(bulkheads.bulkhead("fineract").getMetrics().getAvailableConcurrentCalls()).isEqualTo(20);
            assertThat(rates.rateLimiter("fineract").getMetrics().getAvailablePermissions()).isEqualTo(500);
        });
        CBS.resetAll();
        circuits.circuitBreaker("fineract").reset();
    }

    @Test
    void repeatedScheduleRequestsUseExactScheduleCommandHeadersAndMapping() throws Exception {
        successfulStubs();
        for (int repeat = 0; repeat < 2; repeat++) {
            submit(REQUEST).andExpect(status().isOk()).andExpect(header().string(CORRELATION, "test-trace.1"))
                    .andExpect(jsonPath("$.code").value("SUCCESS"))
                    .andExpect(jsonPath("$.message").value(successMessage))
                    .andExpect(jsonPath("$.data.productId").value(1))
                    .andExpect(jsonPath("$.data.productName").value("Personal Loan"))
                    .andExpect(jsonPath("$.data.currency").value("IDR"))
                    .andExpect(jsonPath("$.data.loanAmount").value(5000000.00))
                    .andExpect(jsonPath("$.data.annualInterestRate").value(12.0))
                    .andExpect(jsonPath("$.data.loanTermInDays").value(365))
                    .andExpect(jsonPath("$.data.totalInterest").value(330927.33))
                    .andExpect(jsonPath("$.data.totalRepayment").value(5330927.33))
                    .andExpect(jsonPath("$.data.monthlyInstallment").value(444243.94))
                    .andExpect(jsonPath("$.data.repaymentSchedule.length()").value(12))
                    .andExpect(jsonPath("$.data.repaymentSchedule[0].installmentNumber").value(1))
                    .andExpect(jsonPath("$.data.repaymentSchedule[0].dueDate").value("2027-01-04"))
                    .andExpect(jsonPath("$.data.repaymentSchedule[11].installmentAmount").value(444243.99))
                    .andExpect(jsonPath("$.data.repaymentSchedule[11].remainingPrincipal").value(0.0));
        }
        CBS.verify(8, anyRequestedFor(urlMatching(".*"))
                .withHeader(CORRELATION, equalTo("test-trace.1"))
                .withHeader("Fineract-Platform-TenantId", equalTo("test-tenant"))
                .withBasicAuth(new BasicCredentials("test-user", "test-password")));
        CBS.verify(2, postRequestedFor(urlEqualTo(SCHEDULE))
                .withRequestBody(equalToJson(fixture("schedule-request.json"))));
        CBS.verify(2, postRequestedFor(urlMatching(".*")));
        CBS.verify(0, anyRequestedFor(urlEqualTo("/loans")));
        assertThat(CBS.getAllServeEvents().reversed().stream().map(event -> event.getRequest().getUrl()).toList())
                .containsExactly(CLIENT, PRODUCT, BUSINESS_DATE, SCHEDULE, CLIENT, PRODUCT, BUSINESS_DATE, SCHEDULE);
        assertThat(MDC.get("correlationId")).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "null",
            "{\"customerId\":null,\"productId\":1,\"amount\":1,\"tenorMonths\":1}",
            "{\"customerId\":1,\"productId\":null,\"amount\":1,\"tenorMonths\":1}",
            "{\"customerId\":1,\"productId\":1,\"amount\":0,\"tenorMonths\":1}",
            "{\"customerId\":1,\"productId\":1,\"amount\":1,\"tenorMonths\":1.5}",
            "{\"customerId\":1,\"productId\":1,\"amount\":\"1\",\"tenorMonths\":1}",
            "{\"customerId\":\"1\",\"productId\":1,\"amount\":1,\"tenorMonths\":1}",
            "{\"customerId\":1,\"productId\":1,\"amount\":1,\"tenorMonths\":1,\"extra\":true}",
            "{\"customerId\":1,\"customerId\":2,\"productId\":1,\"amount\":1,\"tenorMonths\":1}",
            "{\"customerId\":9223372036854775808,\"productId\":1,\"amount\":1,\"tenorMonths\":1}",
            "{\"customerId\":1,\"productId\":1,\"amount\":1,\"tenorMonths\":1} {}"})
    void strictValidationAvoidsCbs(String body) throws Exception {
        error(submit(body), 400, "INVALID_REQUEST");
        CBS.verify(0, anyRequestedFor(urlMatching(".*")));
    }

    @Test
    void missingOrInvalidCorrelationIdIsReplacedInHeaderAndError() throws Exception {
        for (String supplied : new String[]{"", "invalid trace"}) {
            MockHttpServletRequestBuilder request =
                    MockMvcRequestBuilders.post(loanPath).contentType(MediaType.APPLICATION_JSON).content("{}");
            if (!supplied.isEmpty()) {
                request.header(CORRELATION, supplied);
            }
            MvcResult result = mvc.perform(request).andExpect(status().isBadRequest()).andReturn();
            String id = result.getResponse().getHeader(CORRELATION);
            assertThat(id).matches("[a-f0-9-]{36}");
            assertThat(result.getResponse().getContentAsString()).contains("\"correlationId\":\"" + id + "\"");
            assertThat(MDC.get("correlationId")).isNull();
        }
    }

    @Test
    void inactiveCustomerStopsBeforeProduct() throws Exception {
        CBS.stubFor(get(urlEqualTo(CLIENT)).willReturn(okJson("{\"id\":1,\"active\":false}")));
        error(submit(REQUEST), 422, "CUSTOMER_INACTIVE");
        CBS.verify(0, getRequestedFor(urlEqualTo(PRODUCT)));
    }

    @Test
    void mismatchingCustomerResponseIsAnIntegrationError() throws Exception {
        CBS.stubFor(get(urlEqualTo(CLIENT)).willReturn(okJson("{\"id\":2,\"active\":true}")));
        error(submit(REQUEST), 502, "CBS_INTEGRATION_ERROR");
        CBS.verify(1, getRequestedFor(urlEqualTo(CLIENT)));
    }

    @ParameterizedTest
    @CsvSource({"5000000.001,12,INVALID_LOAN_AMOUNT", "999999.99,12,INVALID_LOAN_AMOUNT",
            "20000000.01,12,INVALID_LOAN_AMOUNT", "5000000,2,INVALID_LOAN_TENOR", "5000000,25,INVALID_LOAN_TENOR"})
    void productBoundariesAndPrecisionApplyBeforeBusinessDate(String amount, int tenor, String code) throws Exception {
        successfulStubs();
        error(submit(REQUEST.replace("5000000", amount).replace("Months\":12", "Months\":" + tenor)), 422, code);
        CBS.verify(0, getRequestedFor(urlEqualTo(BUSINESS_DATE)));
    }

    @ParameterizedTest
    @CsvSource({"\"IDR\",\"USD\"", "repaymentEvery\": 1,repaymentEvery\": 2",
            "multiDisburseLoan\": false,multiDisburseLoan\": true",
            "isLinkedToFloatingInterestRates\": false,isLinkedToFloatingInterestRates\": true",
            "isLinkedToFloatingInterestRates\": false,linkedToFloatingInterestRates\": true",
            "isInterestRecalculationEnabled\": false,interestRecalculationEnabled\": true"})
    void unsupportedProductConfigurationsAreRejected(String oldValue, String newValue) throws Exception {
        successfulStubs();
        CBS.stubFor(get(urlEqualTo(PRODUCT)).willReturn(okJson(fixture("product.json").replace(oldValue, newValue))));
        error(submit(REQUEST), 422, "LOAN_PRODUCT_UNAVAILABLE");
        CBS.verify(0, getRequestedFor(urlEqualTo(BUSINESS_DATE)));
    }

    @Test
    void availabilityUsesBusinessDateEvenWhenCobDateIsInRange() throws Exception {
        successfulStubs();
        CBS.stubFor(get(urlEqualTo(PRODUCT)).willReturn(okJson(fixture("product.json")
                .replace("\"currency\":", "\"closeDate\": [2026,12,3], \"currency\":"))));
        error(submit(REQUEST), 422, "LOAN_PRODUCT_UNAVAILABLE");
        CBS.verify(1, getRequestedFor(urlEqualTo(BUSINESS_DATE)));
        CBS.verify(0, postRequestedFor(urlMatching(".*")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"[]", "[{\"type\":\"COB_DATE\",\"date\":[2026,12,3]}]",
            "[{\"type\":\"BUSINESS_DATE\",\"date\":[2026,2,30]}]", "[{\"type\":\"BUSINESS_DATE\"}]",
            "[{\"type\":\"BUSINESS_DATE\",\"date\":[2026,12,4.0]}]",
            "[{\"type\":\"BUSINESS_DATE\",\"date\":[2026,12,4]},{\"type\":\"BUSINESS_DATE\",\"date\":[2026,12,4]}]"})
    void brokenBusinessDateResponsesFailWithoutRetry(String cbsResponse) throws Exception {
        successfulStubs();
        CBS.stubFor(get(urlEqualTo(BUSINESS_DATE)).willReturn(okJson(cbsResponse)));
        error(submit(REQUEST), 502, "CBS_INTEGRATION_ERROR");
        CBS.verify(1, getRequestedFor(urlEqualTo(BUSINESS_DATE)));
        CBS.verify(0, postRequestedFor(urlMatching(".*")));
    }

    @ParameterizedTest
    @CsvSource({"/clients/1,404,502,CBS_INTEGRATION_ERROR", "/loanproducts/1,404,502,CBS_INTEGRATION_ERROR",
            "/clients/1,401,502,CBS_INTEGRATION_ERROR", "/loanproducts/1,403,502,CBS_INTEGRATION_ERROR",
            "/businessdate,400,502,CBS_INTEGRATION_ERROR", "/businessdate,500,502,CBS_INTEGRATION_ERROR"})
    void externalErrorsAreSanitizedAndNonRetryable(String path, int upstream, int http, String code) throws Exception {
        successfulStubs();
        CBS.stubFor(get(urlEqualTo(path)).willReturn(aResponse().withStatus(upstream).withBody("private CBS details")));
        error(submit(REQUEST), http, code).andExpect(content().string(org.hamcrest.Matchers.not(
                org.hamcrest.Matchers.containsString("private CBS details"))));
        CBS.verify(1, getRequestedFor(urlEqualTo(path)));
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 422})
    void scheduleRejectionIsNotRetried(int upstream) throws Exception {
        successfulStubs();
        CBS.stubFor(post(urlEqualTo(SCHEDULE)).willReturn(okJson(fixture("schedule-rejected.json")).withStatus(upstream)));
        error(submit(REQUEST), 422, rejectionCode).andExpect(jsonPath("$.message").value(rejectionMessage));
        CBS.verify(1, postRequestedFor(urlEqualTo(SCHEDULE)));
    }

    @Test
    void malformedScheduleIsNotRetried() throws Exception {
        successfulStubs();
        CBS.stubFor(post(urlEqualTo(SCHEDULE)).willReturn(okJson(fixture("schedule.json").replace("444243.99", "444243.98"))));
        error(submit(REQUEST), 502, "CBS_INTEGRATION_ERROR");
        CBS.verify(1, postRequestedFor(urlEqualTo(SCHEDULE)));
    }

    @Test
    void disbursementFeesRemainInSummaryAndOutOfInstallments() throws Exception {
        successfulStubs();
        String schedule = fixture("schedule.json").replace("\"totalFeeChargesCharged\": 0.00", "\"totalFeeChargesCharged\": 10.01")
                .replace("5330927.33", "5330937.34")
                .replace("\"principalDisbursed\": 5000000.00, \"feeChargesDue\": 0.00, \"totalDueForPeriod\": 0.00",
                        "\"principalDisbursed\": 5000000.00, \"feeChargesDue\": 10.01, \"totalDueForPeriod\": 10.01");
        CBS.stubFor(post(urlEqualTo(SCHEDULE)).willReturn(okJson(schedule)));

        submit(REQUEST).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalFees").value(10.01))
                .andExpect(jsonPath("$.data.totalRepayment").value(5330937.34))
                .andExpect(jsonPath("$.data.monthlyInstallment").value(444243.94))
                .andExpect(jsonPath("$.data.repaymentSchedule.length()").value(12));
    }

    @Test
    void safelyRetriesCalculateScheduleOnTransientFailure() throws Exception {
        successfulStubs();
        CBS.stubFor(post(urlEqualTo(SCHEDULE)).inScenario("schedule retry").whenScenarioStateIs(STARTED)
                .willSetStateTo("recovered").willReturn(aResponse().withStatus(502)));
        submit(REQUEST).andExpect(status().isOk());
        CBS.verify(2, postRequestedFor(urlEqualTo(SCHEDULE))
                .withHeader(CORRELATION, equalTo("test-trace.1"))
                .withRequestBody(equalToJson(fixture("schedule-request.json"))));
    }

    @ParameterizedTest
    @CsvSource({"502,502,CBS_INTEGRATION_ERROR", "503,503,CBS_UNAVAILABLE", "504,504,CBS_TIMEOUT"})
    void transientFailureExhaustsConfiguredAttempts(int upstream, int http, String code) throws Exception {
        CBS.stubFor(get(urlEqualTo(CLIENT)).willReturn(aResponse().withStatus(upstream).withHeader("Retry-After", "60")));
        error(submit(REQUEST), http, code);
        CBS.verify(3, getRequestedFor(urlEqualTo(CLIENT)));
        CBS.verify(0, getRequestedFor(urlEqualTo(PRODUCT)));
    }

    @Test
    void configuredCircuitOpensWithoutAffectingLiveness() throws Exception {
        CBS.stubFor(get(urlEqualTo(CLIENT)).willReturn(aResponse().withStatus(503)));
        for (int request = 0; request < 3; request++) {
            error(submit(REQUEST), 503, "CBS_UNAVAILABLE");
        }
        error(submit(REQUEST), 503, "CBS_CIRCUIT_OPEN");
        assertThat(circuits.circuitBreaker("fineract").getState()).isEqualTo(CircuitBreaker.State.OPEN);
        error(submit(REQUEST), 503, "CBS_CIRCUIT_OPEN");
        CBS.verify(10, getRequestedFor(urlEqualTo(CLIENT)));
        mvc.perform(MockMvcRequestBuilders.get("/actuator/health")).andExpect(status().isServiceUnavailable());
        mvc.perform(MockMvcRequestBuilders.get("/actuator/health/liveness"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
        mvc.perform(MockMvcRequestBuilders.get("/actuator/metrics/resilience4j.circuitbreaker.state"))
                .andExpect(status().isOk());
    }

    @Test
    void readTimeoutIsRetriedThenRecovers() throws Exception {
        successfulStubs();
        CBS.stubFor(get(urlEqualTo(CLIENT)).inScenario("slow customer").whenScenarioStateIs(STARTED)
                .willSetStateTo("recovered").willReturn(okJson(fixture("client.json")).withFixedDelay(1100)));
        submit(REQUEST).andExpect(status().isOk());
        CBS.verify(2, getRequestedFor(urlEqualTo(CLIENT)));
    }

    @Test
    @Timeout(10)
    void overallDeadlineStopsAResponseThatContinuesSendingBytes() throws Exception {
        successfulStubs();
        CBS.stubFor(post(urlEqualTo(SCHEDULE)).willReturn(okJson(fixture("schedule.json")).withChunkedDribbleDelay(25, 4500)));
        error(submit(REQUEST), 504, "CBS_TIMEOUT");
        CBS.verify(1, postRequestedFor(urlEqualTo(SCHEDULE)));
    }

    @Test
    void swaggerUiUsesVersionedYamlAndManagementExposureIsRestricted() throws Exception {
        mvc.perform(MockMvcRequestBuilders.get("/v3/api-docs/swagger-config"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.url").value("/openapi.yaml"));
        mvc.perform(MockMvcRequestBuilders.get("/openapi.yaml"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString(loanPath)));
        mvc.perform(MockMvcRequestBuilders.get("/actuator/health/liveness"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
        mvc.perform(MockMvcRequestBuilders.get("/actuator/env"))
                .andExpect(status().isNotFound());
    }


    @ParameterizedTest
    @CsvSource({"/clients/1,customer-not-found.json,CUSTOMER_NOT_FOUND",
            "/loanproducts/1,product-not-found.json,LOAN_PRODUCT_NOT_FOUND"})
    void recognizedNotFoundFormsMapToPublicErrors(String path, String response, String code) throws Exception {
        successfulStubs();
        CBS.stubFor(get(urlEqualTo(path)).willReturn(okJson(fixture(response)).withStatus(404)));

        error(submit(REQUEST), 404, code);

        CBS.verify(1, getRequestedFor(urlEqualTo(path)));
        CBS.verify(0, postRequestedFor(urlEqualTo(SCHEDULE)));
    }

    @ParameterizedTest
    @CsvSource({"/clients/0,0,1,customer-not-found.json,CUSTOMER_NOT_FOUND",
            "/loanproducts/-1,1,-1,product-not-found.json,LOAN_PRODUCT_NOT_FOUND"})
    void nonPositiveIdsAreLookedUpAccordingToTheContract(String path, long customer, long product,
                                                         String response, String code) throws Exception {
        successfulStubs();
        CBS.stubFor(get(urlEqualTo(path)).willReturn(okJson(fixture(response)).withStatus(404)));
        String input = """
                {"customerId":%d,"productId":%d,"amount":5000000,"tenorMonths":12}
                """.formatted(customer, product);

        error(submit(input), 404, code);

        CBS.verify(1, getRequestedFor(urlEqualTo(path)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1e101", "123456789012345678901234567890123456789"})
    void rejectsExcessDecimalPrecisionAndExponentBeforeCbs(String amount) throws Exception {
        error(submit(REQUEST.replace("5000000", amount)), 400, "INVALID_REQUEST");

        CBS.verify(0, anyRequestedFor(urlMatching(".*")));
    }

    @Test
    void oversizedBodyAndUnsupportedMediaTypeUseTheSameContract() throws Exception {
        error(submit(REQUEST + " ".repeat(8192)), 400, "INVALID_REQUEST");
        error(mvc.perform(MockMvcRequestBuilders.post(loanPath).contentType(MediaType.TEXT_PLAIN)
                .header(CORRELATION, "test-trace.1").content(REQUEST)), 400, "INVALID_REQUEST");

        CBS.verify(0, anyRequestedFor(urlMatching(".*")));
    }

    private ResultActions error(ResultActions result, int http, String code) throws Exception {
        return result.andExpect(status().is(http)).andExpect(header().string(CORRELATION, "test-trace.1"))
                .andExpect(jsonPath("$.correlationId").value("test-trace.1")).andExpect(jsonPath("$.code").value(code));
    }

    private ResultActions submit(String body) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.post(loanPath).contentType(MediaType.APPLICATION_JSON)
                .header(CORRELATION, "test-trace.1").content(body));
    }

    private void successfulStubs() throws IOException {
        CBS.stubFor(get(urlEqualTo(CLIENT)).willReturn(okJson(fixture("client.json"))));
        CBS.stubFor(get(urlEqualTo(PRODUCT)).willReturn(okJson(fixture("product.json"))));
        CBS.stubFor(get(urlEqualTo(BUSINESS_DATE)).willReturn(okJson(fixture("business-date.json"))));
        CBS.stubFor(post(urlEqualTo(SCHEDULE)).willReturn(okJson(fixture("schedule.json"))));
    }

    private String fixture(String name) throws IOException {
        try (InputStream in = Objects.requireNonNull(getClass().getResourceAsStream("/fineract/" + name))) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
