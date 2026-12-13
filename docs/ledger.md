# Demo account and ledger

Banking core owns the `banking` schema. Its first account flow is deliberately small: an active Firebase identity with approved simulated KYC can open one demo INR account. The flow posts a fixed synthetic credit of INR 10,000.00. It has no cash value and cannot be withdrawn, transferred, or used outside this demo.

The opening transaction creates the customer liability account, the journal, two equal postings, the balance projections, the account row, and an audit event in one database transaction. The journal debits `SIMULATED_FUNDING_EXPENSE_INR` and credits the customer's liability ledger account. Ledger projections use debit-positive signed balances; the account API exposes the customer liability as a positive INR amount string. Amounts use PostgreSQL `NUMERIC(20,2)` and Java `BigDecimal`.

Account opening requires a UUID `Idempotency-Key` plus CSRF protection. Calls for the same identity are serialized in the database. Retries with the same key return the prior result, and retries using a new key still return the one account allowed per identity. Banking core reads the original session cookie, verifies it independently, and calls the customer service's eligibility contract. Customer service returns eligibility only when its profile is active and simulated KYC status is `APPROVED`; an unavailable customer service fails the account-opening request closed.

## Local configuration

Account persistence is disabled by default. Start the local PostgreSQL container when you are ready to use it:

```sh
docker compose --profile infra up -d postgres
```

Set `BANKING_DATA_ENABLED=true`, `BANKING_DATABASE_URL`, `BANKING_DATABASE_USER`, and `BANKING_DATABASE_PASSWORD` for banking core. Configure `CUSTOMER_DATA_ENABLED=true` and the customer database settings as described in [customer profile setup](customer-profiles.md). For local processes, use `CUSTOMER_SERVICE_URL=http://localhost:8081`; when wiring the Compose network later, use `http://customer-service:8080`. Both services and the gateway also need the same Firebase project and credentials. Activate the `local` Spring profile for all three when using local HTTP.

The local Compose database currently creates a single development user. For a hardened deployment, provision separate customer and banking database users with access only to their service schema, and keep migration privileges separate from runtime privileges. Keep the database and Firebase credentials outside Git.

## Internal transfers

Customers can add another active demo account using its random demo reference, then send INR 1.00–10,000.00. A customer cannot add their own account. The UTC daily outbound limit is INR 20,000.00. Amounts above INR 5,000.00 are recorded as pending and reserve available balance in a hold; an `OPERATIONS_OFFICER` or `ADMIN` must decide. The reviewer must be a different Firebase identity from the transfer maker. Rejections release the hold, while approvals consume it and post the ledger movement.

For each posting, banking core locks sender and recipient account rows in stable ID order, then checks status, available funds, currency, and the daily limit inside the transaction. It stores an idempotency fingerprint scoped to the sender and operation. A matching retry returns the saved result; using the same key with a different beneficiary or amount returns 409. Transfer completion, both liability postings, account projections, hold state, approval record, audit events, and receipt are committed together. Customers can view the latest 50 sent and completed received receipts.

## Cheque and external payment simulations

Customers can submit an outbound cheque-clearance or external-transfer simulation for INR 1.00–10,000.00. The app never prints a cheque or calls a payment provider. All cheque simulations require independent operations review. Low-score external-transfer simulations settle immediately in a synthetic clearing ledger; higher-risk ones reserve available funds pending a different `OPERATIONS_OFFICER` or `ADMIN` identity's decision. Rejection releases the reservation. Both automatic and reviewed settlement use balanced postings, receipts, audit records and outbox events.

Risk signals are deterministic rules, not a fraud model: amount at least INR 2,000 adds 35 points; three recent outbound transactions adds 20; recent outbound value above INR 5,000 adds 25; a first-time counterparty adds 10; and a cheque adds 20. Scores are capped at 100: below 35 is `LOW`, 35–59 is `REVIEW`, and 60 or more is `HIGH`. The score and rule names are persisted with each payment and are visible to operations staff. These thresholds are for a learning demo only.

Account freezes can block new transfers and approvals, but there is no staff freeze-management endpoint. Reversals, reconciliation, database privilege separation and live PostgreSQL acceptance remain outstanding. Do not treat demo balances as real funds or this service as production banking software.
