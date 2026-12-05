package com.iaa.feign;

import com.iaa.exception.ErrorCode;
import com.iaa.exception.FineractException;
import feign.Response;
import feign.codec.ErrorDecoder;

public final class FineractErrorDecoder implements ErrorDecoder {
    @Override
    public Exception decode(String methodKey, Response response) {
        int status = response.status();
        return switch (status) {
            case 502 -> new FineractException(ErrorCode.CBS_INTEGRATION_ERROR, true, status);
            case 503 -> new FineractException(ErrorCode.CBS_UNAVAILABLE, true, status);
            case 504 -> new FineractException(ErrorCode.CBS_TIMEOUT, true, status);
            case 404 -> new FineractException(notFound(methodKey), false, status);
            case 400, 422 -> new FineractException(methodKey.startsWith("FineractClient#calculateSchedule(")
                    ? ErrorCode.LOAN_SCHEDULE_REJECTED : ErrorCode.CBS_INTEGRATION_ERROR, false, status);
            default -> new FineractException(ErrorCode.CBS_INTEGRATION_ERROR, false, status);
        };
    }

    private ErrorCode notFound(String methodKey) {
        if (methodKey.startsWith("FineractClient#customer(")) {
            return ErrorCode.CUSTOMER_NOT_FOUND;
        }
        if (methodKey.startsWith("FineractClient#product(")) {
            return ErrorCode.LOAN_PRODUCT_NOT_FOUND;
        }
        return ErrorCode.CBS_INTEGRATION_ERROR;
    }
}
