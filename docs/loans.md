# Synthetic demo loans

Banking core includes a learning simulation for loan applications and repayments. It is not an offer of credit, does not run a credit check, and has no cash value. It stores no government identifiers or documents. Applications require the customer's active demo account and approved simulated KYC. A separate database-assigned `OPERATIONS_OFFICER` or `ADMIN` must approve or reject each application; the borrower cannot review their own application.

The fixed demo APR is 6% nominal annual interest, with a 3- or 6-month schedule and a principal between INR 100.00 and INR 5,000.00. The schedule uses monthly compounding and rounds each interest component to paise; the final principal installment is adjusted to clear the remaining principal. One pending or active loan is allowed per account.

Approval atomically records a balanced disbursement journal: debit a loan receivable asset and credit the customer's account liability. The demo account balance increases in the same transaction. Repayment settles one complete installment at a time from available demo balance. It debits the customer liability and credits principal back from the loan receivable, with interest credited to a simulated income ledger. Repayments lock the loan and account rows, check active transfer holds and available balance, update the schedule and balance projections, and persist an idempotent receipt and audit event in that transaction.

Every application and repayment write requires CSRF protection and a UUID `Idempotency-Key`. Staff permissions are resolved from the customer service on every review call, and banking core also verifies the session cookie independently. API paths and payloads are in [loans.yaml](../contracts/openapi/loans.yaml).

The feature requires the same opt-in banking database, Firebase session and customer-service configuration described in [ledger setup](ledger.md). No real lending, collections, bank transfer, or credit decision capability is present. Production PostgreSQL and end-to-end acceptance checks remain necessary.
