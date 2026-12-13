# Phase 1 checkpoint — 17 November 2026

## Verified

- Maven reactor builds all five services; 20 HTTP/security tests pass.
- Frontend type checking, 3 API-client tests and production build pass using Node 22.
- Two Playwright tests pass: connected services and unavailable services.
- All five service metadata routes passed through both localhost:8080 and localhost:3000.
- PostgreSQL, Redis and Kafka containers reported healthy.
- All application images built successfully. The final web-container update reported healthy.

## Resume next session

1. Run a single Compose update and recheck all container health and gateway smoke tests. Two overlapping updates during the previous session caused one stale-container error; the later web update succeeded. Verify the complete final state together.
2. Complete Jenkins administrator setup, enroll a trusted build agent and run both Jenkinsfiles. The controller was started, but no Jenkins job execution has been verified.
3. Verify remote GitHub pushes and CI status, then mark Phase 1 complete.

No Firebase authentication, business transactions or cloud deployment is implemented yet. Dependency containers are ready for later integrations, not evidence that services use them already.

Useful commands from the backend repository:

```sh
docker compose -f compose.yaml -f compose.web.yaml --profile infra up -d --wait
docker compose -f compose.yaml -f compose.web.yaml --profile infra ps
python3 scripts/smoke.py
python3 scripts/smoke.py http://localhost:3000
```

## Coding update — 3 December 2026

Infrastructure/Jenkins work deferred at the user's request. Authentication coding is on `feature/firebase-auth` in both repositories.

- Backend reactor: 32 tests pass (20 foundation tests, 12 authentication/security tests).
- Frontend: typecheck, 14 unit/contract tests, 5 Playwright tests and production build pass on Node 22.
- Frontend npm audit reports zero vulnerabilities after pinning compatible Firebase peers and the patched gRPC transitive dependency.
- Browser tests use intercepted server responses; Java HTTP tests inject a fake identity provider. The real Firebase adapter compiles, and real Firebase browser packages initialize together in a no-network contract test. No live Firebase account sign-in has been tested.
- Both GitHub remotes still return Repository not found; no code was pushed.

## Customer profile coding — 14 December 2026

The `feature/customer-profiles` branch includes persistent profile and role tables, simulated KYC case and audit tables, customer API endpoints, independent customer-service session verification, gateway routing, and React profile and review screens. The KYC flow records declarations only as a submission event and does not collect identity documents. Verify actual PostgreSQL and Firebase integrations before treating those external dependencies as accepted. Privileged-role provisioning, accounts, balances and transfers remain future coding work.

Next coding milestone: persistent customer/role mapping and service-level identity propagation, followed by onboarding. First connect a Firebase project for a real-provider acceptance check when account setup is convenient. Docker, Jenkins enrollment and cloud hosting remain deferred, not completed.
