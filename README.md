# Integration Analyst Assessment

## Documentation

| Document | Description |
|---|---|
| [Architecture Analysis](docs/answer/Answer-No_1-Architecture-Analysis.docx)
| [Functional Specification](docs/answer/answer-no-2/FSD.md) | Functional and non-functional requirements |
| [Technical Specification](docs/answer/answer-no-2/TSD.md) | Technical design and integration flow |
| [Data Mapping](docs/answer/answer-no-2/data-mapping.md) | Request, response, and error mapping |
| [OpenAPI Specification](api/openapi.yaml) | API contract |

## Local Environment Setup

Use JDK 21, export the settings in [.env.example](.env.example), and run `./gradlew bootRun`. Prepare the test tenant and business date using the [Apache Fineract Setup Guide](docs/FINERACT-LOCAL-SETUP.md).

Use `POST /api/v1/loans/calculate-repayment-schedule` or open Swagger UI at `http://localhost:8080/swagger-ui.html`. Schedule calculation is read-only.

## Postman and Tests

For CBS test data, follow the setup sequence in the [Apache Fineract Postman collection](postman-collection/apache-fineract.postman_collection.json). Use `PUT` for the `enable-business-date` update.
Run `./gradlew clean build` to build the application and execute the JUnit and WireMock tests.
