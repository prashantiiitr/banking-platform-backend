# Architecture and ownership

| Service | Owns in later phases | Phase 1 endpoint |
|---|---|---|
| Gateway | API routing; coarse access controls | `/api/v1/platform/gateway` |
| Customer | Firebase UID mapping, customer profiles, KYC, beneficiaries | `/api/v1/platform/customer-service` |
| Banking core | Accounts, journal/postings, balance projections, holds, transfers | `/api/v1/platform/banking-core` |
| Notification | Delivery requests, inbox and delivery outcomes | `/api/v1/platform/notification-service` |
| Reporting | Rebuildable projections and statements | `/api/v1/platform/reporting-service` |

Each service has its own application entry point, configuration, tests and image. No service depends on another service's Java code. A single PostgreSQL server may contain isolated schemas/roles in Phase 3; cross-service table access is forbidden. Database users and migrations are added when their domain models exist, not as unused placeholders.

Financial atomicity remains inside banking core. Transactional outbox + Kafka + consumer inbox arrive with events; Redis is for caches/rate limits, never balance authority. API metadata and process health do not prove dependency readiness or financial correctness.

## Security baseline and threat model

- Only GET health and platform metadata routes are allowed. All other requests are denied; CSRF protection remains enabled.
- No passwords, service-account files or real customer data belong in Git, images or logs.
- The Compose network is local development; internal services are not published to the host. Gateway is bound to loopback. Production TLS and service-to-service trust are later gates.
- Firebase identities, ownership rules, role mapping and session revocation are Phase 2. No local users are registered; Firebase will supply identity in Phase 2.
- Risks to test later: IDOR, staff privilege escalation, CSRF, replayed transfers, stale permissions, duplicate events and lost audit evidence.
- Prefer independent authentication verification at each business service; do not trust user identity headers from the gateway without validation.

## Contracts

Base path `/api/v1`. Health returns process health; platform metadata returns service/version/stage. Future errors use RFC 9457 Problem Details with a correlation identifier. Future amounts are decimal strings, times UTC ISO-8601, and IDs opaque. Pagination and idempotency contracts will be specified before financial endpoints.
