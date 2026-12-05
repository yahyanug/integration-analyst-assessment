package com.iaa.filter;

import com.iaa.config.LoanInboundProperties;
import com.iaa.dto.response.ErrorResponse;
import com.iaa.exception.ErrorCode;
import com.iaa.util.BodyLimitInputStream;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Semaphore;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ServletRequestPathUtils;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectWriter;

@Slf4j
@Component
@EnableConfigurationProperties(LoanInboundProperties.class)
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class LoanAdmissionFilter extends OncePerRequestFilter {
    private static final PathPattern LOAN_ENDPOINT =
            PathPatternParser.defaultInstance.parse("/api/v1/loans/calculate-repayment-schedule");

    private final long maxBodyBytes;
    private final Semaphore admission;
    private final Counter bodyRejections;
    private final Counter admissionRejections;
    private final ObjectWriter errorWriter;

    public LoanAdmissionFilter(LoanInboundProperties properties, MeterRegistry metrics, ObjectMapper mapper) {
        maxBodyBytes = properties.getMaxBodyBytes();
        admission = new Semaphore(properties.getMaxConcurrentRequests());
        bodyRejections = metrics.counter("loan.inbound.payload.rejections", "reason", "body_size");
        admissionRejections = metrics.counter("loan.inbound.admission.rejections");
        errorWriter = mapper.writerFor(ErrorResponse.class);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !HttpMethod.POST.matches(request.getMethod())
                || !LOAN_ENDPOINT.matches(ServletRequestPathUtils.parseAndCache(request).pathWithinApplication());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getContentLengthLong() > maxBodyBytes) {
            bodyRejections.increment();
            reject(response, ErrorCode.INVALID_REQUEST, "body_size");
            return;
        }
        // A consumes mismatch may be rejected before MVC selects the loan controller and its advice.
        if (!hasJsonContentType(request.getContentType())) {
            reject(response, ErrorCode.INVALID_REQUEST, "content_type");
            return;
        }
        if (!admission.tryAcquire()) {
            admissionRejections.increment();
            reject(response, ErrorCode.CBS_UNAVAILABLE, "admission");
            return;
        }
        try {
            chain.doFilter(new BoundedRequest(request, maxBodyBytes), response);
        } finally {
            admission.release();
        }
    }

    private boolean hasJsonContentType(String contentType) {
        if (contentType == null) {
            return false;
        }
        try {
            return MediaType.APPLICATION_JSON.includes(MediaType.parseMediaType(contentType));
        } catch (InvalidMediaTypeException invalid) {
            return false;
        }
    }

    private void reject(HttpServletResponse response, ErrorCode code, String reason) throws IOException {
        log.atDebug().addKeyValue("reason", reason).addKeyValue("status", code.getStatus().value())
                .log("Loan request rejected");
        response.setStatus(code.getStatus().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        errorWriter.writeValue(response.getOutputStream(), new ErrorResponse(code.name(), code.getMessage(),
                MDC.get(CorrelationIdFilter.MDC_KEY), List.of()));
    }

    private static final class BoundedRequest extends HttpServletRequestWrapper {
        private final long maxBodyBytes;
        private ServletInputStream input;
        private BufferedReader reader;

        private BoundedRequest(HttpServletRequest request, long maxBodyBytes) {
            super(request);
            this.maxBodyBytes = maxBodyBytes;
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            if (reader != null) {
                throw new IllegalStateException("Request body is already open as a reader");
            }
            if (input == null) {
                input = boundedStream();
            }
            return input;
        }

        @Override
        public BufferedReader getReader() throws IOException {
            if (input != null) {
                throw new IllegalStateException("Request body is already open as an input stream");
            }
            if (reader == null) {
                String encoding = getCharacterEncoding();
                InputStreamReader body = encoding == null
                        ? new InputStreamReader(boundedStream(), StandardCharsets.ISO_8859_1)
                        : new InputStreamReader(boundedStream(), encoding);
                reader = new BufferedReader(body);
            }
            return reader;
        }

        private ServletInputStream boundedStream() throws IOException {
            ServletInputStream source = super.getInputStream();
            BodyLimitInputStream limited = new BodyLimitInputStream(source, maxBodyBytes);
            return new ServletInputStream() {
                @Override
                public int read() throws IOException {
                    return limited.read();
                }

                @Override
                public int read(byte[] bytes, int offset, int length) throws IOException {
                    return limited.read(bytes, offset, length);
                }

                @Override
                public long skip(long length) throws IOException {
                    return limited.skip(length);
                }

                @Override
                public int available() throws IOException {
                    return limited.available();
                }

                @Override
                public void close() throws IOException {
                    limited.close();
                }

                @Override
                public boolean isFinished() {
                    return source.isFinished();
                }

                @Override
                public boolean isReady() {
                    return source.isReady();
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    source.setReadListener(listener);
                }
            };
        }
    }
}
