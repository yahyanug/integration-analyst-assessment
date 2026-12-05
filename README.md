# Integration Analyst Assessment

## 1. Overview

A backend application developed for the Integration Analyst technical assessment, demonstrating system architecture analysis, functional and technical specification design, and integration between an Online Lending System and Apache Fineract as the Core Banking System (CBS).

The application provides a loan repayment simulation service that retrieves customer information, loan product configuration, and the current business date from Apache Fineract before calculating a repayment schedule.

All financial calculations are performed by Apache Fineract. The application validates, orchestrates, and maps the integration results without creating or modifying actual loan applications or financial transactions.

## 2. Technology Stack

| Technology | Purpose |
|---|---|
| Java 21 | Programming language |
| Spring Boot | Backend application framework |
| Spring Cloud OpenFeign | External API integration |
| Apache HttpClient 5 | HTTP connection management |
| Apache Fineract | Core Banking System |
| Resilience4j | Fault tolerance and resilience |
| MapStruct | Data mapping |
| Lombok | Boilerplate reduction |
| Spring Boot Actuator | Application monitoring |
| Micrometer | Application metrics |
| OpenAPI 3.1 | API specification |
| Swagger UI | Interactive API documentation |
| Gradle | Build and dependency management |
| JUnit and Mockito | Unit testing |
| WireMock | Integration testing |
| JaCoCo | Code coverage reporting |
| Docker and Docker Compose | Application containerization |
| Trivy | Vulnerability scanning |
| Postman | API testing |

## 3. Documentation

| Document | Description |
|---|---|
| [Architecture Analysis](docs/answer/Answer-No_1-Architecture-Analysis.docx) | System architecture analysis and proposed integration design |
| [Functional Specification Document](docs/answer/answer-no-2/FSD.md) | Functional requirements, business rules, and acceptance criteria |
| [Technical Specification Document](docs/answer/answer-no-2/TSD.md) | Technical design, integration flow, and resilience strategy |
| [Data Mapping](docs/answer/answer-no-2/data-mapping.md) | Request, response, and error mapping between systems |
| [OpenAPI Specification](api/openapi.yaml) | API contract and response definitions |
| [Apache Fineract Setup Guide](docs/FINERACT-LOCAL-SETUP.md) | Local CBS environment and test data preparation |

## 4. System Architecture

The application acts as an integration layer between the Online Lending System and Apache Fineract.

```text
Online Lending System
         |
         | REST API
         v
  Integration Service
         |
         +-- Request Validation
         +-- Business Validation
         +-- Resilience and Fault Tolerance
         +-- Data Mapping
         +-- Error Handling
         |
         | HTTPS / REST API
         v
   Apache Fineract
   Core Banking System
```

Apache Fineract remains the authoritative source for customer information, loan product configuration, business dates, and financial calculations.

## 5. Implemented Features

### Business Features

- Customer existence and active status validation.
- Loan product retrieval and availability validation.
- Loan amount and tenor validation.
- CBS business date retrieval.
- Loan repayment schedule calculation.
- Financial data validation and precision protection.
- Standardized API responses and business error handling.

### Resilience and Resource Management

- Connection, read, and connection acquisition timeouts.
- Overall request deadline.
- Bounded retry with exponential backoff and jitter.
- Circuit breaker.
- Outbound rate limiting.
- Bulkhead isolation.
- HTTP connection pooling.
- Inbound concurrency protection.
- Request and response payload size limits.
- JSON numeric precision and nesting protection.
- Graceful application shutdown.

### Security and Observability

- HTTPS integration with certificate and hostname verification.
- Externalized credentials and configuration.
- PKCS12 truststore support.
- Sensitive information protection.
- Correlation ID and request tracing.
- Structured application logging.
- Application health checks and metrics.
- Non-root Docker container.
- Read-only container filesystem.
- Container resource limits and log rotation.

## 6. Prerequisites

Ensure the following components are available:

- Java Development Kit (JDK) 21.
- Docker Engine or Docker Desktop.
- Docker Compose v2.
- Git.
- Postman (optional).
- A running Apache Fineract instance.

Gradle is provided through the included Gradle Wrapper.

## 7. Apache Fineract Setup

The application uses a locally deployed Apache Fineract instance due to intermittent connectivity and request timeouts encountered with the shared public demo environment.

Follow the [Apache Fineract Local Setup Guide](docs/FINERACT-LOCAL-SETUP.md) to prepare the CBS environment, business date, customer data, and loan product configuration.

Official repository:

https://github.com/apache/fineract

Default local CBS API:

```text
https://localhost:8443/fineract-provider/api/v1
```

Start Apache Fineract separately from the lending API. Use an active customer, an eligible loan product, and a valid `BUSINESS_DATE` in the configured tenant.

## 8. Environment Configuration

Create a local environment configuration file:

```bash
cp .env.example .env
```

Configure the required environment variables according to the local CBS environment.

| Variable | Description |
|---|---|
| FINERACT_BASE_URL | Apache Fineract API base URL |
| FINERACT_USERNAME | CBS authentication username |
| FINERACT_PASSWORD | CBS authentication password |
| FINERACT_TENANT_ID | CBS tenant identifier |
| FINERACT_TRUST_STORE_HOST_PATH | Local PKCS12 truststore path for Docker |
| FINERACT_TRUST_STORE_PASSWORD | PKCS12 truststore password |
| FINERACT_TRUST_STORE | Truststore resource for JVM execution |
| SERVER_PORT | Application port |
| LOAN_REQUEST_DEADLINE | Overall request deadline |
| FINERACT_CONNECT_TIMEOUT | CBS connection timeout |
| FINERACT_READ_TIMEOUT | CBS response read timeout |
| FINERACT_RETRY_MAX_ATTEMPTS | Maximum attempts including the initial call. The remaining retries are shared across one schedule request. |
| FINERACT_RATE_LIMIT | Outbound rate limit |
| FINERACT_MAX_CONCURRENT_CALLS | Maximum concurrent CBS calls |

Additional configuration properties and default values are available in:

```text
src/main/resources/application.yaml
```

Actual credentials, certificates, and truststore files are excluded from version control.

## 9. TLS Truststore Setup

Reuse `certs/fineract-trust-local.p12` if it contains the current Fineract certificate. Create a PKCS12 truststore when setting up a new checkout or replacing the CBS certificate.

The following commands can be executed using Git Bash or a compatible shell.

Retrieve the server certificate:

```bash
mkdir -p certs

keytool -printcert \
  -sslserver localhost:8443 \
  -rfc > certs/fineract.crt
```

Compare the SHA-256 fingerprint against a certificate obtained from the trusted Fineract deployment. For the local setup, verify that the certificate SAN covers `localhost` for the host JVM and `host.docker.internal` for Docker Desktop.

```bash
keytool -printcert -v -file certs/fineract.crt
```

Import the verified certificate:

```bash
keytool -importcert \
  -alias fineract \
  -file certs/fineract.crt \
  -keystore certs/fineract-trust-local.p12 \
  -storetype PKCS12
```

Verify the truststore:

```bash
keytool -list \
  -keystore certs/fineract-trust-local.p12 \
  -storetype PKCS12
```

Configure the corresponding environment variables:

```dotenv
FINERACT_TRUST_STORE_HOST_PATH=./certs/fineract-trust-local.p12
FINERACT_TRUST_STORE_PASSWORD=
```

Set `FINERACT_TRUST_STORE_PASSWORD` in `.env` to the password entered when creating the PKCS12 store. The `FINERACT_BASE_URL` hostname must match the CBS certificate.

TLS certificate and hostname verification must remain enabled. Importing a certificate into a truststore does not bypass hostname verification.

## 10. Running the Application

### Option A — Docker Compose (Recommended)

Ensure Apache Fineract is running before starting the application.

Configure FINERACT_BASE_URL using a hostname that is reachable from the application container and matches the CBS certificate.

For Docker Desktop, the example configuration uses:

```dotenv
FINERACT_BASE_URL=https://host.docker.internal:8443/fineract-provider/api/v1
```

This hostname requires a matching CBS certificate identity. Adjust the URL to match the existing trusted CBS endpoint when necessary.

Validate the Docker Compose configuration:

```bash
docker compose config --quiet
```

Build and start the application:

```bash
docker compose up -d --build --wait
```

Check the container status:

```bash
docker compose ps
```

View application logs:

```bash
docker compose logs -f lending-api
```

Stop the application:

```bash
docker compose down
```

The Apache Fineract environment is managed separately.

### Option B — Local JVM Execution

Configure the environment variables for local execution using the appropriate CBS hostname:

```bash
export FINERACT_BASE_URL=https://localhost:8443/fineract-provider/api/v1
export FINERACT_TRUST_STORE="file:$(pwd)/certs/fineract-trust-local.p12"
```

Set `FINERACT_USERNAME`, `FINERACT_PASSWORD`, `FINERACT_TENANT_ID`, and `FINERACT_TRUST_STORE_PASSWORD` in the same shell. Gradle reads these environment variables from the shell.

Start the application:

```bash
./gradlew bootRun
```

On Windows PowerShell, set the credentials, tenant ID, and truststore password in the shell as above, then set the host URL and absolute truststore URI.

```powershell
$env:FINERACT_BASE_URL = 'https://localhost:8443/fineract-provider/api/v1'
$env:FINERACT_TRUST_STORE = ([Uri]::new((Resolve-Path .\certs\fineract-trust-local.p12).Path)).AbsoluteUri
.\gradlew.bat bootRun
```

The default application URL is:

```text
http://localhost:8080
```

## 11. API Documentation

| Resource | URL |
|---|---|
| Swagger UI | http://localhost:8080/swagger-ui.html |
| OpenAPI Specification | http://localhost:8080/openapi.yaml |
| Application Health | http://localhost:8080/actuator/health |
| Liveness | http://localhost:8080/actuator/health/liveness |
| Readiness | http://localhost:8080/actuator/health/readiness |
| Metrics | http://localhost:8080/actuator/metrics |

## 12. Loan Repayment Simulation

**Endpoint**

```http
POST /api/v1/loans/calculate-repayment-schedule
Content-Type: application/json
```

**Sample Request**

```json
{
  "customerId": 1,
  "productId": 1,
  "amount": 5000000,
  "tenorMonths": 12
}
```

Replace customerId and productId with valid identifiers from the configured Apache Fineract instance.

The requested amount and tenor must comply with the selected loan product configuration.

### Integration Flow

1. Validate the incoming request.
2. Retrieve and validate customer information.
3. Retrieve the loan product and validate the amount and tenor.
4. Retrieve the current CBS `BUSINESS_DATE`.
5. Validate product availability on that date.
6. Request repayment schedule calculation from Apache Fineract.
7. Validate and map the CBS response.
8. Return the loan simulation result.

### Expected Result

A successful request returns HTTP 200 with a SUCCESS response code containing the loan simulation summary and detailed repayment schedule.

Refer to the [OpenAPI Specification](api/openapi.yaml) for the complete response structure, validation rules, and error codes.

## 13. Postman Collections

The following Postman collections are provided:

| Collection | Purpose |
|---|---|
| [Apache Fineract](postman-collection/apache-fineract.postman_collection.json) | CBS configuration, test data preparation, and direct API verification |
| [Online Lending API](postman-collection/loan-api.postman_collection.json) | Functional API verification and error handling scenarios |

Set `loanApiBaseUrl`, `loanCustomerId`, and `loanProductId` in the Online Lending API collection. For direct Fineract checks, supply `fineractUsername` and `fineractPassword` through a private Postman environment and run **Read and calculate**. The manual CBS setup folder changes tenant data and is disabled by default.

## 14. Build and Testing

Build the application:

```bash
./gradlew clean build
```

Run unit and WireMock integration tests together with JaCoCo.

```bash
./gradlew test jacocoTestReport
```

On Windows, use `.\gradlew.bat test jacocoTestReport`.

Generate the Spring Boot executable JAR:

```bash
./gradlew bootJar
```

Generate the JaCoCo coverage report:

```bash
./gradlew jacocoTestReport
```

Test reports:

```text
build/reports/tests/test/index.html
```

Code coverage report:

```text
build/reports/jacoco/test/html/index.html
```

Automated tests cover business validation, financial data integrity, API contracts, integration behavior, error handling, and resilience mechanisms.

WireMock is used to simulate Apache Fineract responses without requiring a running CBS instance for automated integration tests.

## 15. Security Considerations

- Credentials are externalized through environment variables.
- TLS certificate and hostname verification remain enabled.
- Local certificates and truststores are excluded from version control.
- Sensitive information must not be included in application logs.
- External requests are protected by configurable resilience policies.
- Vulnerability scanning is performed locally using Trivy.
- The Docker image runs with a non-root user.
- The Docker Compose configuration restricts filesystem access and container capabilities.

## 16. Assumptions and Limitations

- Apache Fineract is the source of truth for financial calculations.
- Customers and loan products must already exist in the CBS.
- The configured tenant must have one valid `BUSINESS_DATE`. Supported products use IDR, monthly repayments, fixed interest, and a single disbursement.
- Loan simulation is read-only and does not create loan applications or financial transactions.
- Simulation results are estimates and do not represent loan approval.
- Rate limiting and circuit breaker state are managed at the application instance level.
- Customer authentication and authorization are outside the initial implementation scope.
- CI/CD, formal SIT/UAT, and dedicated performance and load testing are outside the scope of this assessment.
- The implementation is intended for a controlled assessment environment and requires further validation before production deployment.

## 17. Future Enhancements

Potential enhancements beyond the initial assessment scope include:

- Customer authentication and authorization.
- Loan application and approval workflows.
- PostgreSQL persistence.
- Redis caching and distributed rate limiting.
- Kafka-based asynchronous event processing.
- Distributed tracing and centralized monitoring.
- CI/CD automation.
- Performance and scalability testing.

These enhancements are not required to execute the current loan simulation service.