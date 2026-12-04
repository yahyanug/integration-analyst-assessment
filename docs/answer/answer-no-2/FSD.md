# Functional Specification Document

**Feature:** Loan Simulation

The loan simulation feature allows customers to calculate estimated loan installments, total interest, total repayment, and repayment schedules before submitting a loan application.

## 1. Business Objective

- Provide customers with clear information about their estimated loan repayments.
- Ensure loan calculations follow the Core Banking System configuration.
- Provide a reliable and consistent loan simulation service.

## 2. Scope

### In Scope

- Customer validation.
- Loan product validation.
- Loan amount and tenor validation.
- Loan repayment simulation.
- Repayment schedule retrieval.
- Business and integration error handling.

### Out of Scope

- Customer registration and authentication.
- Loan application.
- Credit scoring.
- Loan approval.
- Loan disbursement.
- Loan repayment processing.

## 3. Business Rules

| ID | Business Rule |
|---|---|
| BR-01 | The customer must exist and be active. |
| BR-02 | The loan product must exist and be available. |
| BR-03 | The loan amount must be within the product limits. |
| BR-04 | The loan tenor must be within the product limits. |
| BR-05 | The interest rate must follow the loan product configuration. |
| BR-06 | Loan calculations must be performed by the Core Banking System. |
| BR-07 | Loan simulation must not create or modify an actual loan application. |
| BR-08 | Simulation results must reflect the repayment schedule returned by the Core Banking System. |
| BR-09 | Loan simulation must use the current business date provided by the Core Banking System. |

## 4. Functional Requirements

| ID | Requirement |
|---|---|
| FR-01 | Accept customer ID, product ID, loan amount, and tenor. |
| FR-02 | Validate customer information. |
| FR-03 | Retrieve and validate loan product configuration. |
| FR-04 | Validate the requested loan amount and tenor. |
| FR-05 | Request loan simulation from the Core Banking System. |
| FR-06 | Return loan amount, interest rate, total interest, fees, and total repayment. |
| FR-07 | Return detailed repayment schedules. |
| FR-08 | Return appropriate error responses for invalid requests. |
| FR-09 | Handle external system failures without returning incorrect simulation results. |
| FR-10 | Retrieve the current business date from the Core Banking System before calculating the loan simulation. |

## 5. Non-Functional Requirements

| ID | Category | Requirement |
|---|---|---|
| NFR-01 | Performance | Minimize unnecessary external API calls and resource usage. |
| NFR-02 | Reliability | Handle temporary external system failures safely. |
| NFR-03 | Availability | Prevent repeated external system failures from affecting the entire application. |
| NFR-04 | Data Accuracy | Preserve monetary precision and CBS calculation results. |
| NFR-05 | Consistency | Repeated simulation requests must not create duplicate loan applications or financial transactions. |
| NFR-06 | Security | Protect credentials and sensitive customer information. |
| NFR-07 | Observability | Support request tracing, application logging, and monitoring. |
| NFR-08 | Maintainability | Maintain clear separation of responsibilities and reusable components. |
| NFR-09 | Testability | Support automated testing for normal, invalid, boundary, and failure scenarios. |
| NFR-10 | Responsiveness | Return a controlled error when the external system cannot respond within the configured time limit. |

## 6. Loan Product Configuration

| Parameter | Value |
|---|---|
| Product Name | Personal Loan |
| Currency | IDR |
| Minimum Amount | 1,000,000 |
| Maximum Amount | 20,000,000 |
| Default Amount | 5,000,000 |
| Minimum Tenor | 3 months |
| Maximum Tenor | 24 months |
| Default Tenor | 12 months |
| Annual Interest Rate | 12% |
| Interest Method | Declining Balance |
| Repayment Frequency | Monthly |
| Amortization | Equal Installments |

## 7. Acceptance Criteria

| ID | Scenario | Expected Result |
|---|---|---|
| AC-01 | Valid simulation request | Simulation result is returned successfully. |
| AC-02 | Invalid request parameters | Request is rejected. |
| AC-03 | Customer does not exist | Customer not found error is returned. |
| AC-04 | Inactive customer | Request is rejected. |
| AC-05 | Invalid or unavailable loan product | Request is rejected. |
| AC-06 | Amount outside product limits | Request is rejected. |
| AC-07 | Tenor outside product limits | Request is rejected. |
| AC-08 | Temporary CBS failure | The system attempts safe recovery within the configured limits. |
| AC-09 | Persistent CBS failure | A controlled error response is returned. |
| AC-10 | Repeated simulation request | No loan application or financial transaction is created. |
| AC-11 | Successful calculation | Monetary values and repayment schedules match the CBS response. |
| AC-12 | Valid CBS business date | Simulation uses the current CBS business date. |
| AC-13 | Missing or invalid CBS business date | A controlled integration error is returned. |

## 8. Assumptions

- Apache Fineract is used as the external Core Banking System.
- Customers and loan products are already registered in Fineract.
- Customer and product identifiers correspond to Fineract identifiers.
- Loan product configuration is defined for assessment purposes.
- Product configuration may change and must be retrieved from the Core Banking System.
- Customer authentication and authorization will be implemented in the extended development phase.
- Simulation results are estimates and do not represent loan approval.
- The initial implementation is intended for a controlled testing environment.
- The business date is managed by the Core Banking System and may differ from the application system date.
- The CBS business date must be initialized before loan simulation can be performed.