package com.iaa.feign;

import com.iaa.exception.BodyLimitExceededException;
import com.iaa.exception.ErrorCode;
import com.iaa.exception.FineractException;
import com.iaa.exception.FineractException.Kind;
import com.iaa.util.BodyLimitInputStream;
import feign.Response;
import feign.codec.ErrorDecoder;
import java.io.EOFException;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.zip.ZipException;
import org.apache.hc.core5.http.ConnectionClosedException;
import org.apache.hc.core5.http.MalformedChunkCodingException;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.exc.JacksonIOException;
import tools.jackson.core.exc.StreamConstraintsException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;

public final class FineractErrorDecoder implements ErrorDecoder {
    private static final int MAX_ERROR_BODY_BYTES = 16 * 1024;
    private static final String CODE_FIELD = "userMessageGlobalisationCode";
    private static final String DOMAIN_RULE_VIOLATION = "validation.msg.domain.rule.violation";
    private static final String VALIDATION_ERRORS = "validation.msg.validation.errors.exist";
    private static final String RESOURCE_NOT_FOUND = "error.msg.resource.not.found";
    private static final String CLIENT_NOT_FOUND = "error.msg.client.id.invalid";
    private static final String CLIENT_NOT_FOUND_WITH_ID = "error.msg.client.not.found.with.client.id";
    private static final String PRODUCT_NOT_FOUND = "error.msg.loanproduct.id.invalid";

    private final ObjectReader errorReader;

    public FineractErrorDecoder(ObjectMapper mapper) {
        errorReader = mapper.reader()
                .with(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .without(StreamReadFeature.AUTO_CLOSE_SOURCE)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    @Override
    public Exception decode(String methodKey, Response response) {
        int status = response.status();
        return switch (status) {
            case 401 -> integrationFailure(Kind.AUTHENTICATION, status);
            case 400, 403, 404, 422 -> decodeClientError(methodKey, response);
            case 502 -> integrationFailure(Kind.TRANSIENT, status);
            case 503 -> new FineractException(ErrorCode.CBS_UNAVAILABLE, Kind.TRANSIENT, status);
            case 504 -> new FineractException(ErrorCode.CBS_TIMEOUT, Kind.TRANSIENT, status);
            default -> integrationFailure(status >= 500 ? Kind.UPSTREAM_FAILURE : Kind.INVALID_REQUEST, status);
        };
    }

    private FineractException decodeClientError(String methodKey, Response response) {
        int status = response.status();
        boolean calculateSchedule = methodKey.startsWith("FineractClient#calculateSchedule(");
        if (status == 403 && (!calculateSchedule
                || response.headers().keySet().stream().anyMatch("WWW-Authenticate"::equalsIgnoreCase))) {
            return integrationFailure(Kind.AUTHENTICATION, status);
        }

        JsonNode error;
        try {
            error = readError(response.body());
        } catch (BodyLimitExceededException | StreamConstraintsException failure) {
            return new FineractException(ErrorCode.CBS_INTEGRATION_ERROR, Kind.MALFORMED_RESPONSE, status, failure);
        } catch (SocketTimeoutException failure) {
            return new FineractException(ErrorCode.CBS_TIMEOUT, Kind.UPSTREAM_FAILURE, status, failure);
        } catch (ConnectionClosedException | MalformedChunkCodingException | EOFException | ZipException failure) {
            return new FineractException(ErrorCode.CBS_INTEGRATION_ERROR, Kind.MALFORMED_RESPONSE, status, failure);
        } catch (IOException failure) {
            return new FineractException(ErrorCode.CBS_UNAVAILABLE, Kind.UPSTREAM_FAILURE, status, failure);
        }
        if (error == null) {
            return integrationFailure(status == 403 ? Kind.AUTHENTICATION : Kind.MALFORMED_RESPONSE, status);
        }

        ErrorCode businessCode;
        if (status == 404) {
            businessCode = missingResource(methodKey, error, calculateSchedule);
        } else {
            businessCode = calculateSchedule ? scheduleRejection(error) : null;
        }
        if (businessCode != null) {
            return new FineractException(businessCode, Kind.BUSINESS, status);
        }

        if (status == 403 && !DOMAIN_RULE_VIOLATION.equals(code(error))) {
            return integrationFailure(Kind.AUTHENTICATION, status);
        }
        return integrationFailure(Kind.INVALID_REQUEST, status);
    }

    private JsonNode readError(Response.Body body) throws IOException {
        if (body == null) {
            return null;
        }
        if (body.length() != null && body.length() > MAX_ERROR_BODY_BYTES) {
            throw new BodyLimitExceededException();
        }
        try {
            // Feign closes the response body after error decoding.
            JsonNode error = errorReader.readTree(new BodyLimitInputStream(body.asInputStream(), MAX_ERROR_BODY_BYTES));
            if (error == null || !error.isObject() || code(error) == null) {
                return null;
            }
            JsonNode details = error.path("errors");
            if (!details.isMissingNode() && !details.isNull()) {
                if (!details.isArray()) {
                    return null;
                }
                for (JsonNode detail : details) {
                    if (!detail.isObject() || code(detail) == null) {
                        return null;
                    }
                }
            }
            return error;
        } catch (JacksonIOException failure) {
            throw failure.getCause();
        } catch (StreamConstraintsException failure) {
            throw failure;
        } catch (JacksonException failure) {
            return null;
        }
    }

    private String code(JsonNode error) {
        JsonNode candidate = error.path(CODE_FIELD);
        if (!candidate.isTextual()) {
            return null;
        }
        String value = candidate.asString();
        return value.isBlank() ? null : value;
    }

    private ErrorCode missingResource(String methodKey, JsonNode error, boolean calculateSchedule) {
        if ((calculateSchedule || methodKey.startsWith("FineractClient#customer("))
                && (identifiesResource(error, CLIENT_NOT_FOUND) || identifiesResource(error, CLIENT_NOT_FOUND_WITH_ID))) {
            return ErrorCode.CUSTOMER_NOT_FOUND;
        }
        if ((calculateSchedule || methodKey.startsWith("FineractClient#product(")) && identifiesResource(error, PRODUCT_NOT_FOUND)) {
            return ErrorCode.LOAN_PRODUCT_NOT_FOUND;
        }
        return null;
    }

    private boolean identifiesResource(JsonNode error, String expectedCode) {
        String globalCode = code(error);
        if (expectedCode.equals(globalCode)) {
            return true;
        }
        JsonNode details = error.path("errors");
        if (!RESOURCE_NOT_FOUND.equals(globalCode) || details.size() == 0) {
            return false;
        }
        for (JsonNode detail : details) {
            if (!expectedCode.equals(code(detail))) {
                return false;
            }
        }
        return true;
    }

    private ErrorCode scheduleRejection(JsonNode error) {
        String globalCode = code(error);
        ErrorCode result = businessCode(globalCode);
        if (result == null && !DOMAIN_RULE_VIOLATION.equals(globalCode) && !VALIDATION_ERRORS.equals(globalCode)) {
            return null;
        }
        for (JsonNode detail : error.path("errors")) {
            ErrorCode detailCode = businessCode(code(detail));
            if (detailCode == null) {
                return null;
            }
            if (result == null) {
                result = detailCode;
            } else if (result != detailCode) {
                result = ErrorCode.LOAN_SCHEDULE_REJECTED;
            }
        }
        return result;
    }

    private ErrorCode businessCode(String code) {
        return switch (code) {
            case "error.msg.client.not.active.exception" -> ErrorCode.CUSTOMER_INACTIVE;
            case "error.msg.office.product.not.found",
                 "error.msg.loan.application.submitted.on.date.cannot.be.before.the.loan.product.start.date",
                 "error.msg.loan.application.submitted.on.date.cannot.be.after.the.loan.product.close.date" ->
                    ErrorCode.LOAN_PRODUCT_UNAVAILABLE;
            case "validation.msg.loan.principal.amount.is.not.within.min.max.range",
                 "validation.msg.loan.principal.is.less.than.min",
                 "validation.msg.loan.principal.is.greater.than.max" -> ErrorCode.INVALID_LOAN_AMOUNT;
            case "validation.msg.loan.numberOfRepayments.is.not.within.expected.range",
                 "validation.msg.loan.numberOfRepayments.is.less.than.min",
                 "validation.msg.loan.numberOfRepayments.lesser.than.minimumNumberOfRepayments",
                 "validation.msg.loan.numberOfRepayments.greater.than.maximumNumberOfRepayments",
                 "validation.msg.loan.numberOfRepayments.is.greater.than.max" -> ErrorCode.INVALID_LOAN_TENOR;
            case "error.msg.loan.application.disbursement.date.on.non.working.day",
                 "error.msg.loan.application.disbursement.date.on.holiday",
                 "error.msg.loan.submittal.cannot.be.before.client.activation.date",
                 "error.msg.loan.submittal.cannot.be.before.client.transfer.date",
                 "error.msg.loan.days.between.first.repayment.and.disbursal.are.less.than.minimum.allowed" ->
                    ErrorCode.LOAN_SCHEDULE_REJECTED;
            default -> null;
        };
    }

    private FineractException integrationFailure(Kind kind, int status) {
        return new FineractException(ErrorCode.CBS_INTEGRATION_ERROR, kind, status);
    }
}
