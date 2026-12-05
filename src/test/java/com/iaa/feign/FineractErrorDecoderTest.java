package com.iaa.feign;

import com.iaa.exception.ErrorCode;
import com.iaa.exception.FineractException;
import com.iaa.exception.FineractException.Kind;
import com.iaa.support.FineractFixtures;
import feign.Request;
import feign.Response;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class FineractErrorDecoderTest {
    private static final String CUSTOMER = "FineractClient#customer(long,Options)";
    private static final String PRODUCT = "FineractClient#product(long,Options)";
    private static final String SCHEDULE = "FineractClient#calculateSchedule(FineractScheduleRequest,Options)";
    private final FineractErrorDecoder decoder = new FineractErrorDecoder(JsonMapper.builder().build());

    @ParameterizedTest
    @CsvSource({"401,AUTHENTICATION,CBS_INTEGRATION_ERROR", "429,INVALID_REQUEST,CBS_INTEGRATION_ERROR",
            "500,UPSTREAM_FAILURE,CBS_INTEGRATION_ERROR", "502,TRANSIENT,CBS_INTEGRATION_ERROR",
            "503,TRANSIENT,CBS_UNAVAILABLE", "504,TRANSIENT,CBS_TIMEOUT"})
    void classifiesUpstreamStatusWithoutReadingUnneededErrorPayload(int status, Kind kind, ErrorCode code) {
        Response.Body body = mock(Response.Body.class);

        assertFailure(decoder.decode(CUSTOMER, response(status).body(body).build()), status, kind, code);

        verifyNoInteractions(body);
    }

    @Test
    void recognizesBothCustomerNotFoundFormatsAndTheProductDetail() {
        assertFailure(decode(CUSTOMER, 404, FineractFixtures.json("customer-not-found.json")),
                404, Kind.BUSINESS, ErrorCode.CUSTOMER_NOT_FOUND);
        assertFailure(decode(CUSTOMER, 404, envelope("error.msg.client.id.invalid", "")),
                404, Kind.BUSINESS, ErrorCode.CUSTOMER_NOT_FOUND);
        assertFailure(decode(PRODUCT, 404, FineractFixtures.json("product-not-found.json")),
                404, Kind.BUSINESS, ErrorCode.LOAN_PRODUCT_NOT_FOUND);
        assertFailure(decode(CUSTOMER, 404, FineractFixtures.json("product-not-found.json")),
                404, Kind.INVALID_REQUEST, ErrorCode.CBS_INTEGRATION_ERROR);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{", "{}",
            "{\"userMessageGlobalisationCode\":\"known\",\"errors\":{}}",
            "{\"userMessageGlobalisationCode\":\"known\",\"userMessageGlobalisationCode\":\"duplicate\"}"})
    void rejectsMalformedOrAmbiguousErrorsWithoutExposingBody(String body) {
        Exception result = decode(CUSTOMER, 404, body);

        assertFailure(result, 404, Kind.MALFORMED_RESPONSE, ErrorCode.CBS_INTEGRATION_ERROR);
        assertThat(result).hasMessage(ErrorCode.CBS_INTEGRATION_ERROR.getMessage());
    }

    @ParameterizedTest
    @CsvSource({"error.msg.client.not.active.exception,CUSTOMER_INACTIVE",
            "error.msg.office.product.not.found,LOAN_PRODUCT_UNAVAILABLE",
            "validation.msg.loan.principal.is.less.than.min,INVALID_LOAN_AMOUNT",
            "validation.msg.loan.numberOfRepayments.is.greater.than.max,INVALID_LOAN_TENOR",
            "error.msg.loan.application.disbursement.date.on.holiday,LOAN_SCHEDULE_REJECTED"})
    void usesOnlyRecognizedScheduleBusinessCodes(String detail, ErrorCode expected) {
        String body = envelope("validation.msg.domain.rule.violation", detail(detail));
        assertFailure(decode(SCHEDULE, 422, body), 422, Kind.BUSINESS, expected);
    }

    @Test
    void recognizesMixedBusinessRejectionsButDoesNotTrustAnUnrecognizedDetail() {
        String amount = detail("validation.msg.loan.principal.is.less.than.min");
        String tenor = detail("validation.msg.loan.numberOfRepayments.is.greater.than.max");
        assertFailure(decode(SCHEDULE, 400, envelope("validation.msg.validation.errors.exist", amount + "," + tenor)),
                400, Kind.BUSINESS, ErrorCode.LOAN_SCHEDULE_REJECTED);
        assertFailure(decode(SCHEDULE, 400, envelope("validation.msg.validation.errors.exist", amount + "," + detail("unrecognized"))),
                400, Kind.INVALID_REQUEST, ErrorCode.CBS_INTEGRATION_ERROR);
        assertFailure(decode(SCHEDULE, 403, envelope("validation.msg.domain.rule.violation", detail("unrecognized"))),
                403, Kind.INVALID_REQUEST, ErrorCode.CBS_INTEGRATION_ERROR);
    }

    @Test
    void keepsUnauthorizedResponsesSeparateFromScheduleBusinessRejections() {
        String body = FineractFixtures.json("schedule-rejected.json");

        assertFailure(decode(CUSTOMER, 403, body), 403, Kind.AUTHENTICATION, ErrorCode.CBS_INTEGRATION_ERROR);
        assertFailure(decode(SCHEDULE, 403, body), 403, Kind.BUSINESS, ErrorCode.LOAN_SCHEDULE_REJECTED);
        assertFailure(decoder.decode(SCHEDULE, response(403).headers(Map.of("WWW-Authenticate", List.of("Basic")))
                .body(body, StandardCharsets.UTF_8).build()), 403, Kind.AUTHENTICATION, ErrorCode.CBS_INTEGRATION_ERROR);
        assertFailure(decoder.decode(SCHEDULE, response(403).build()), 403, Kind.AUTHENTICATION, ErrorCode.CBS_INTEGRATION_ERROR);
    }

    private Exception decode(String method, int status, String body) {
        return decoder.decode(method, response(status).body(body, StandardCharsets.UTF_8).build());
    }

    private Response.Builder response(int status) {
        return Response.builder().status(status).request(Request.create(Request.HttpMethod.GET, "https://localhost/test",
                Map.of(), (Request.Body) null, null));
    }

    private String envelope(String code, String details) {
        return "{\"userMessageGlobalisationCode\":\"" + code + "\",\"errors\":[" + details + "]}";
    }

    private String detail(String code) {
        return "{\"userMessageGlobalisationCode\":\"" + code + "\"}";
    }

    private void assertFailure(Exception failure, int upstream, Kind kind, ErrorCode code) {
        assertThat(failure).isInstanceOfSatisfying(FineractException.class, result -> {
            assertThat(result.getKind()).isEqualTo(kind);
            assertThat(result.getUpstreamStatus()).isEqualTo(upstream);
            assertThat(result.getCode()).isEqualTo(code);
            assertThat(result.isRetryable()).isEqualTo(kind == Kind.TRANSIENT);
        });
    }
}
