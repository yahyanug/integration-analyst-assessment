# Technical Specification Document

The Loan Simulation API integrates with Apache Fineract to calculate loan repayment schedules based on customer information, loan product configuration, loan amount, and tenor.

The implementation focuses on reliability, performance, data accuracy, maintainability, security, and fault tolerance.

## 1. Technology Stack

| Technology | Purpose |
|---|---|
| Java 21 | Programming language |
| Spring Boot | Application framework |
| Gradle | Build and dependency management |
| OpenFeign | External REST API integration |
| Resilience4j | Retry, circuit breaker, and rate limiting |
| SLF4J & Logback | Application logging |
| Spring Boot Actuator | Health monitoring |
| Micrometer | Application metrics |
| OpenAPI 3.1 | API specification |
| Docker | Application containerization |
| Apache Fineract | External Core Banking System |

## 2. System Architecture

```mermaid
flowchart LR
    Client[API Consumer]

    subgraph Application[Spring Boot Application]
        Filter[Request Filter]
        Controller[Loan Controller]
        Service[Loan Service]
        Integration[Fineract Integration]
        Resilience[Resilience Layer]
        Handler[Exception Handler]

        Filter --> Controller
        Controller --> Service
        Service --> Integration
        Integration --> Resilience

        Controller -. Exception .-> Handler
        Service -. Exception .-> Handler
    end

    CBS[Apache Fineract]

    Client <--> Filter
    Resilience <--> CBS
```

| Component | Responsibility |
|---|---|
| Request Filter | Manage correlation IDs and request tracing. |
| Loan Controller | Handle API requests and request validation. |
| Loan Service | Handle business validation and integration orchestration. |
| Fineract Integration | Handle external API communication and data mapping. |
| Resilience Layer | Handle retry, circuit breaker, and outbound rate limiting. |
| Exception Handler | Convert application and integration exceptions into standardized error responses. |

## 3. API Endpoint

| Parameter | Value |
|---|---|
| Method | POST |
| Endpoint | `/api/v1/loans/calculate-repayment-schedule` |
| Content-Type | application/json |
| Processing Type | Synchronous |
| Operation Type | Read-only simulation |

## 4. External API Dependencies

| Method | Endpoint | Purpose |
|---|---|---|
| GET | `/clients/{clientId}` | Retrieve customer information |
| GET | `/loanproducts/{productId}` | Retrieve loan product configuration |
| GET | `/businessdate` | Retrieve CBS business date |
| POST | `/loans?command=calculateLoanSchedule` | Calculate loan repayment schedule |

External requests use Basic Authentication and the configured Fineract tenant identifier.

## 5. Sequence Diagram

```mermaid
sequenceDiagram
    participant C as API Consumer
    participant A as Loan Controller
    participant S as Loan Service
    participant I as Fineract Integration
    participant F as Apache Fineract

    C->>A: Loan simulation request
    A->>A: Request validation
    A->>S: Process simulation

    S->>I: Retrieve customer
    I->>F: GET /clients/{clientId}
    F-->>I: Customer information
    I-->>S: Customer information

    S->>S: Validate customer

    S->>I: Retrieve loan product
    I->>F: GET /loanproducts/{productId}
    F-->>I: Product configuration
    I-->>S: Product configuration

    S->>S: Validate product configuration, amount and tenor

    S->>I: Retrieve business date
    I->>F: GET /businessdate
    F-->>I: Business date information
    I-->>S: Business date

    S->>S: Validate product availability and business date

    S->>I: Calculate loan schedule
    I->>F: POST /loans?command=calculateLoanSchedule
    F-->>I: Repayment schedule
    I-->>S: Mapped simulation result

    S-->>A: Simulation response
    A-->>C: HTTP 200 OK

    Note over A,F: Validation and integration failures are handled by the exception handling and resilience layers.
```


Integration failures are handled by the resilience and exception handling layers.

## 6. Validation Strategy

### Request Validation

- Required fields.
- Positive customer and product identifiers.
- Positive loan amount.
- Valid monetary precision.
- Positive integer tenor.

### Business Validation

- Customer existence and active status.
- Loan product existence and availability.
- Minimum and maximum loan amount.
- Minimum and maximum loan tenor.
- Supported currency and repayment configuration.

Invalid requests must be rejected before performing unnecessary external API calls.

## 7. Business Date Management

The application retrieves the current business date from Apache Fineract before calculating a loan simulation.

- Select the date with type `BUSINESS_DATE`.
- Use the same business date for the submission and expected disbursement dates.
- Do not use the application system date as a fallback.
- Return HTTP 502 with `CBS_INTEGRATION_ERROR` if the business date is missing or invalid.
- Apply the configured timeout, retry, circuit breaker, and rate limiting policies to the business date API.
- Do not retry successful HTTP responses containing missing or invalid business date data.
- The application must not modify the CBS business date.

## 8. Resilience Strategy

### 8.1 Timeout

Configure connection timeout, read timeout, and an overall request deadline to prevent indefinite waiting.

Initial configuration:

| Parameter | Value |
|---|---|
| Connection Timeout | 1 second |
| Read Timeout | 2 seconds |
| Overall Request Deadline | 10 seconds |

All values are configurable and must be adjusted based on integration testing.

### 8.2 Retry

Retry is applied only to temporary failures and operations that are safe to repeat.

| Failure | Retry |
|---|---|
| Connection failure | Yes |
| Read timeout | Yes |
| HTTP 502 | Yes |
| HTTP 503 | Yes |
| HTTP 504 | Yes |
| HTTP 400 | No |
| HTTP 401/403 | No |
| HTTP 404 | No |
| HTTP 422 | No |
| Business validation error | No |

Initial configuration:

| Parameter | Value |
|---|---|
| Maximum Attempts | 3, including initial attempt |
| Initial Delay | 200 ms |
| Backoff Strategy | Exponential backoff |
| Backoff Multiplier | 2 |
| Jitter | Enabled |

Retries must respect the overall request deadline.

Feign's independent retry mechanism must be disabled to avoid duplicate retry layers.

### 8.3 Circuit Breaker

The circuit breaker prevents repeated requests to an unavailable Core Banking System.

| Parameter | Initial Value |
|---|---|
| Sliding Window Type | Count-based |
| Sliding Window Size | 20 calls |
| Minimum Number of Calls | 10 |
| Failure Rate Threshold | 50% |
| Open State Duration | 30 seconds |
| Half-Open Permitted Calls | 3 |

Only relevant integration failures are included in the circuit breaker failure rate.

Requests rejected by an open circuit breaker return a controlled HTTP 503 response.

### 8.4 Rate Limiting

Apply a configurable outbound rate limit to protect the Core Banking System from excessive requests.

The initial implementation uses instance-level rate limiting. Distributed rate limiting may be introduced in the extended development phase.

### 8.5 Fallback Strategy

The system must not return fabricated or outdated financial calculation results when the Core Banking System is unavailable.

Return a standardized integration error when recovery attempts are exhausted.

## 9. Idempotency Strategy

Loan simulation is a read-only business operation, even though it uses the HTTP POST method.

Repeated simulation requests must not create loan applications or modify financial transactions.

The integration must always use:

`POST /loans?command=calculateLoanSchedule`

An Idempotency-Key and persistent idempotency storage are not required for this operation.

Identical requests may produce different results if the loan product configuration or business date changes.

Persistent idempotency will be introduced for operations that modify business data, such as customer registration and loan application.

## 10. Error Handling

| HTTP Status | Error Code |
|---|---|
| 400 | INVALID_REQUEST |
| 404 | CUSTOMER_NOT_FOUND |
| 404 | LOAN_PRODUCT_NOT_FOUND |
| 422 | CUSTOMER_INACTIVE |
| 422 | LOAN_PRODUCT_UNAVAILABLE |
| 422 | INVALID_LOAN_AMOUNT |
| 422 | INVALID_LOAN_TENOR |
| 422 | LOAN_SIMULATION_REJECTED |
| 500 | INTERNAL_SERVER_ERROR |
| 502 | CBS_INTEGRATION_ERROR |
| 503 | CBS_UNAVAILABLE |
| 503 | CBS_CIRCUIT_OPEN |
| 503 | CBS_RATE_LIMITED |
| 504 | CBS_TIMEOUT |

Feign ErrorDecoder handles external HTTP errors.

A global exception handler converts application exceptions into standardized API responses.

Known CBS business errors are mapped to appropriate business error codes. External authentication failures and unexpected CBS responses are treated as integration errors.

Sensitive external error details must not be exposed to API consumers.

## 11. Observability

### Logging

- Generate or validate a correlation ID for every request.
- Include correlation IDs in application logs and API responses.
- Record external API operation names, response status, and execution duration.
- Record retry attempts and circuit breaker state changes.
- Avoid logging credentials and sensitive customer information.

### Monitoring

Monitor the following metrics:

- API request count.
- API response time.
- External API response time.
- External API failure rate.
- Retry count.
- Circuit breaker state.
- Rate limiter rejection count.

Use Spring Boot Actuator and Micrometer for health checks and metrics.

Application liveness must not depend directly on CBS availability.

## 12. Security

- Store credentials using environment variables or external configuration.
- Use HTTPS for external system communication.
- Maintain TLS certificate and hostname verification.
- Use a dedicated trust configuration for local self-signed certificates.
- Validate incoming request parameters.
- Restrict sensitive Actuator endpoints.
- Do not expose internal exception stack traces.

Authentication and customer-level authorization will be implemented in the extended development phase.

The initial API must not be exposed publicly as a production customer-facing service.

## 13. Performance and Data Integrity

- Reuse HTTP connections through connection pooling.
- Perform early request and business validation.
- Avoid unnecessary external API requests.
- Configure bounded connection and request limits.
- Use BigDecimal for monetary values.
- Preserve monetary precision returned by Fineract.
- Retrieve loan parameters from the CBS product configuration.
- Exclude the disbursement period from repayment installments.
- Preserve final installment rounding adjustments.
- Return the actual repayment schedule instead of recalculating it locally.
- Use a simulation date consistent with the CBS business date.

## 14. Technical Assumptions

- Loan simulation is processed synchronously.
- No application database is required.
- Apache Fineract is the source of truth for customer data, product configuration, and loan calculations.
- Resilience configuration values are initial proposals and may change after testing.