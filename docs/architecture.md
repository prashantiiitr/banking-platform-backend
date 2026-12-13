# Architecture and ownership

| Service | Owns in later phases | Phase 1 endpoint |
|---|---|---|
| Gateway | API routing; coarse access controls | `/api/v1/platform/gateway` |
| Customer | Firebase UID mapping, customer profiles, simulated KYC cases and audit events; beneficiaries remain future work | `/api/v1/platform/customer-service` |
| Banking core | Demo accounts, journals/postings, balance projections, beneficiaries, internal transfers and holds; reversals remain future work | `/api/v1/platform/banking-core` |
| Notification | Delivery requests, inbox and delivery outcomes | `/api/v1/platform/notification-service` |
| Reporting | Rebuildable projections and statements | `/api/v1/platform/reporting-service` |

Each service has its own application entry point, configuration, tests and image. The small `session-security` library contains shared cookie and Firebase identity verification code; domain models and persistence stay inside their owning service. The customer service uses its own `customers` schema and Flyway migration when `CUSTOMER_DATA_ENABLED=true`; banking core and other services must not read its tables. A single PostgreSQL server may contain isolated schemas/roles; cross-service table access is forbidden.

Financial atomicity remains inside banking core. Transactional outbox + Kafka + consumer inbox arrive with events; Redis is for caches/rate limits, never balance authority. API metadata and process health do not prove dependency readiness or financial correctness.

## Security baseline and threat model

- Only GET health and platform metadata routes are allowed. All other requests are denied; CSRF protection remains enabled.
- No passwords, service-account files or real customer data belong in Git, images or logs.
- The Compose network is local development; internal services are not published to the host. Gateway is bound to loopback. Production TLS and service-to-service trust are later gates.
- Firebase identity verification is implemented behind explicit configuration. Persistent customer profiles, database-backed roles and simulated KYC decisions are implemented in customer service. Banking core independently verifies the session cookie, checks eligibility through customer service before account opening, and resolves reviewer roles from customer service before transfer approval. External transfers, account freeze management, reconciliation and staff role provisioning remain future work.
- Risks to test later: IDOR, staff privilege escalation, CSRF, replayed transfers, stale permissions, duplicate events and lost audit evidence.
- Prefer independent authentication verification at each business service; do not trust user identity headers from the gateway without validation.

## Contracts

Base path `/api/v1`. Health returns process health; platform metadata returns service/version/stage. Future errors use RFC 9457 Problem Details with a correlation identifier. Future amounts are decimal strings, times UTC ISO-8601, and IDs opaque. Pagination and idempotency contracts will be specified before financial endpoints.
