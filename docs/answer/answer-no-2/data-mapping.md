# Data Mapping Specification

This document describes the request, response, and error mapping between the Loan Simulation API and Apache Fineract.

## 1. Integration Endpoint

**Application API:**

`POST /api/v1/loans/calculate-repayment-schedule`

**External API:**

`POST /loans?command=calculateLoanSchedule`

## 3. Application Request Mapping

| Field | Java Type | Required | Validation |
|---|---|---|---|
| customerId | Long | Yes | Positive value |
| productId | Long | Yes | Positive value |
| amount | BigDecimal | Yes | Positive value, valid monetary precision |
| tenorMonths | Integer | Yes | Positive integer |

### Example Request

```json
{
  "customerId": 1,
  "productId": 1,
  "amount": 5000000,
  "tenorMonths": 12
}
```

Loan amount and tenor limits are validated against the loan product configuration.

## 4. Customer Data Mapping

**Endpoint:** `GET /clients/{clientId}`

| Fineract Field | Internal Field | Java Type | Validation |
|---|---|---|---|
| id | customerId | Long | Must match requested customer ID |
| active | active | Boolean | Must be true |

Only required customer information is processed. Personal information unrelated to loan simulation is not exposed to the API consumer.

## 5. Loan Product Data Mapping

**Endpoint:** `GET /loanproducts/{productId}`

| Fineract Field | Internal Field | Java Type |
|---|---|---|
| id | productId | Long |
| name | productName | String |
| status | status | String |
| startDate | startDate | LocalDate |
| closeDate | closeDate | LocalDate |
| currency.code | currency | String |
| currency.decimalPlaces | decimalPlaces | Integer |
| minPrincipal | minAmount | BigDecimal |
| maxPrincipal | maxAmount | BigDecimal |
| minNumberOfRepayments | minRepayments | Integer |
| maxNumberOfRepayments | maxRepayments | Integer |
| repaymentEvery | repaymentEvery | Integer |
| repaymentFrequencyType.id | repaymentFrequencyType | Integer |
| interestRatePerPeriod | interestRatePerPeriod | BigDecimal |
| interestRateFrequencyType.id | interestRateFrequencyType | Integer |
| annualInterestRate | annualInterestRate | BigDecimal |
| amortizationType.id | amortizationType | Integer |
| interestType.id | interestType | Integer |
| interestCalculationPeriodType.id | interestCalculationPeriodType | Integer |
| transactionProcessingStrategyCode | transactionProcessingStrategyCode | String |

### Validation Rules

- The product must be active and available on the simulation date.
- The requested amount must be within the configured limits.
- The requested amount must comply with the configured monetary precision.
- The requested tenor must be within the configured limits.
- The initial implementation supports IDR, monthly repayments, fixed interest rates, and single-disbursement products.
- Unsupported product configurations must be rejected.

## 6. Business Date Mapping

**Endpoint:** `GET /businessdate`

### Fineract Response

```json
[
  {
    "description": "Business Date",
    "type": "BUSINESS_DATE",
    "date": [2026, 12, 5]
  },
  {
    "description": "Close of Business Date",
    "type": "COB_DATE",
    "date": [2026, 12, 4]
  }
]
```

### Field Mapping

| Source Field | Internal Field | Java Type |
|---|---|---|
| type | type | String |
| date | businessDate | LocalDate |

### Transformation Rules

- Select the object with type `BUSINESS_DATE`.
- Convert the date array into LocalDate.
- Format the date as `yyyy-MM-dd` when constructing the loan simulation request.
- Ignore `COB_DATE`.
- Reject missing, duplicate, or invalid business date values.
- Do not use the application system date as a fallback.

### Target Mapping

| Source | Target Field | Example |
|---|---|---|
| businessDate | submittedOnDate | 2026-12-05 |
| businessDate | expectedDisbursementDate | 2026-12-05 |

### Error Mapping

Missing or invalid business date values must return HTTP 502 with error code `CBS_INTEGRATION_ERROR`.

## 7. Fineract Request Mapping

| Target Field | Source | Transformation |
|---|---|---|
| customerId (internal) | Application request | Map to clientId |
| clientId | request.customerId | Direct mapping |
| productId | request.productId | Direct mapping |
| principal | request.amount | Direct mapping |
| loanTermFrequency | request.tenorMonths | Direct mapping |
| loanTermFrequencyType | Application configuration | 2 (Months) |
| numberOfRepayments | request.tenorMonths | Direct mapping for monthly installments |
| repaymentEvery | Loan product | Direct mapping |
| repaymentFrequencyType | Loan product | Extract enum ID |
| interestRatePerPeriod | Loan product | Direct mapping |
| amortizationType | Loan product | Extract enum ID |
| interestType | Loan product | Extract enum ID |
| interestCalculationPeriodType | Loan product | Extract enum ID |
| transactionProcessingStrategyCode | Loan product | Direct mapping |
| expectedDisbursementDate | CBS business date | Format as yyyy-MM-dd |
| submittedOnDate | CBS business date | Format as yyyy-MM-dd |
| loanType | Application configuration | individual |
| dateFormat | Application configuration | yyyy-MM-dd |
| locale | Application configuration | en_US |

### Example Fineract Request

```json
{
  "dateFormat": "yyyy-MM-dd",
  "locale": "en_US",
  "clientId": 1,
  "productId": 1,
  "loanType": "individual",
  "principal": 5000000,
  "loanTermFrequency": 12,
  "loanTermFrequencyType": 2,
  "numberOfRepayments": 12,
  "repaymentEvery": 1,
  "repaymentFrequencyType": 2,
  "interestRatePerPeriod": 12,
  "amortizationType": 1,
  "interestType": 0,
  "interestCalculationPeriodType": 1,
  "expectedDisbursementDate": "2026-12-04",
  "submittedOnDate": "2026-12-04",
  "transactionProcessingStrategyCode": "mifos-standard-strategy"
}
```

The dates above are examples from local integration testing and must not be hardcoded in the application.

## 8. Application Response Mapping

### 8.1. Loan Summary

| Source Field | Target Field | Java Type |
|---|---|---|
| request.productId | productId | Long |
| product.name | productName | String |
| currency.code | currency | String |
| totalPrincipalExpected | loanAmount | BigDecimal |
| request.tenorMonths | tenorMonths | Integer |
| loanTermInDays | loanTermInDays | Integer |
| product.annualInterestRate | annualInterestRate | BigDecimal |
| totalInterestCharged | totalInterest | BigDecimal |
| totalFeeChargesCharged | totalFees | BigDecimal |
| totalRepaymentExpected | totalRepayment | BigDecimal |
| First repayment installment amount | monthlyInstallment | BigDecimal |
| periods | repaymentSchedule | List |

### 8.2. Repayment Schedule

| Fineract Field | Target Field | Java Type |
|---|---|---|
| period | installmentNumber | Integer |
| dueDate | dueDate | LocalDate |
| principalDue | principal | BigDecimal |
| interestDue | interest | BigDecimal |
| feeChargesDue | fees | BigDecimal |
| penaltyChargesDue | penalties | BigDecimal |
| totalDueForPeriod | installmentAmount | BigDecimal |
| principalLoanBalanceOutstanding | remainingPrincipal | BigDecimal |

### 8.3. Example Response

```json
{
  "code": "SUCCESS",
  "message": "Loan simulation calculated successfully",
  "data": {
    "productId": 1,
    "productName": "Personal Loan",
    "currency": "IDR",
    "loanAmount": 5000000.00,
    "tenorMonths": 12,
    "loanTermInDays": 365,
    "annualInterestRate": 12,
    "totalInterest": 330927.33,
    "totalFees": 0.00,
    "totalRepayment": 5330927.33,
    "monthlyInstallment": 444243.94,
    "repaymentSchedule": [
      {
        "installmentNumber": 1,
        "dueDate": "2027-01-04",
        "principal": 394243.94,
        "interest": 50000.00,
        "fees": 0.00,
        "penalties": 0.00,
        "installmentAmount": 444243.94,
        "remainingPrincipal": 4605756.06
      },
      {
        "installmentNumber": 2,
        "dueDate": "2027-02-04",
        "principal": 398186.38,
        "interest": 46057.56,
        "fees": 0.00,
        "penalties": 0.00,
        "installmentAmount": 444243.94,
        "remainingPrincipal": 4207569.68
      },
      {
        "installmentNumber": 3,
        "dueDate": "2027-03-04",
        "principal": 402168.24,
        "interest": 42075.70,
        "fees": 0.00,
        "penalties": 0.00,
        "installmentAmount": 444243.94,
        "remainingPrincipal": 3805401.44
      },
      {
        "installmentNumber": 4,
        "dueDate": "2027-04-04",
        "principal": 406189.93,
        "interest": 38054.01,
        "fees": 0.00,
        "penalties": 0.00,
        "installmentAmount": 444243.94,
        "remainingPrincipal": 3399211.51
      },
      {
        "installmentNumber": 5,
        "dueDate": "2027-05-04",
        "principal": 410251.82,
        "interest": 33992.12,
        "fees": 0.00,
        "penalties": 0.00,
        "installmentAmount": 444243.94,
        "remainingPrincipal": 2988959.69
      },
      {
        "installmentNumber": 6,
        "dueDate": "2027-06-04",
        "principal": 414354.34,
        "interest": 29889.60,
        "fees": 0.00,
        "penalties": 0.00,
        "installmentAmount": 444243.94,
        "remainingPrincipal": 2574605.35
      },
      {
        "installmentNumber": 7,
        "dueDate": "2027-07-04",
        "principal": 418497.89,
        "interest": 25746.05,
        "fees": 0.00,
        "penalties": 0.00,
        "installmentAmount": 444243.94,
        "remainingPrincipal": 2156107.46
      },
      {
        "installmentNumber": 8,
        "dueDate": "2027-08-04",
        "principal": 422682.87,
        "interest": 21561.07,
        "fees": 0.00,
        "penalties": 0.00,
        "installmentAmount": 444243.94,
        "remainingPrincipal": 1733424.59
      },
      {
        "installmentNumber": 9,
        "dueDate": "2027-09-04",
        "principal": 426909.69,
        "interest": 17334.25,
        "fees": 0.00,
        "penalties": 0.00,
        "installmentAmount": 444243.94,
        "remainingPrincipal": 1306514.90
      },
      {
        "installmentNumber": 10,
        "dueDate": "2027-10-04",
        "principal": 431178.79,
        "interest": 13065.15,
        "fees": 0.00,
        "penalties": 0.00,
        "installmentAmount": 444243.94,
        "remainingPrincipal": 875336.11
      },
      {
        "installmentNumber": 11,
        "dueDate": "2027-11-04",
        "principal": 435490.58,
        "interest": 8753.36,
        "fees": 0.00,
        "penalties": 0.00,
        "installmentAmount": 444243.94,
        "remainingPrincipal": 439845.53
      },
      {
        "installmentNumber": 12,
        "dueDate": "2027-12-04",
        "principal": 439845.53,
        "interest": 4398.46,
        "fees": 0.00,
        "penalties": 0.00,
        "installmentAmount": 444243.99,
        "remainingPrincipal": 0.00
      }
    ]
  }
}
```
