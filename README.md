# Banking Platform Backend

Five Java microservices in a Maven monorepo. The gateway includes Firebase-backed sessions, customer service supports persistent profiles, roles and simulated KYC, and banking core supports INR demo accounts, internal transfers, simulated loans, and synthetic cheque/external payment flows with balanced ledger entries. These integrations remain disabled until configured. Simulated external payments never contact a provider. Cloud deployment remains future work. See [authentication](docs/authentication.md), [customer profiles](docs/customer-profiles.md), [ledger setup](docs/ledger.md), and the [simulated payments API](contracts/openapi/simulated-payments.yaml).

## Requirements

Java 21, Docker Engine/Compose, and internet access for the first Maven/image downloads. Maven Wrapper is included. No Firebase account or cloud billing is needed for Phase 1.

## Build and test

```sh
./mvnw -B -ntp verify
```

## Run all services

```sh
docker compose up --build -d --wait
python3 scripts/smoke.py
```

Gateway: http://localhost:8080. Only health and versioned foundation metadata are public by default. Customer profile routes require Firebase sessions; profile persistence remains disabled until `CUSTOMER_DATA_ENABLED=true` and PostgreSQL credentials are configured. Internal services have no host port bindings in Compose.

Optional local PostgreSQL, Kafka and Redis:

```sh
docker compose --profile infra up -d --wait
```

These dependencies are provisioned for upcoming phases; current health checks intentionally do not claim the skeletons are integrated with them. Kafka data is disposable in Phase 1; PostgreSQL has a named volume. PostgreSQL localhost port: 5433; Redis: 6380; Kafka: 9092. Defaults are local-only, not deployment credentials.

## Run with React

Place `banking-platform-web` beside this repository, then:

```sh
docker compose -f compose.yaml -f compose.web.yaml up --build -d --wait
```

Open http://localhost:3000. React and `/api` share one origin through Nginx. For frontend hot reload, run `npm ci && npm run dev` in the web repository; Vite proxies `/api` to the gateway on port 8080.

## Run one service without Docker

```sh
./mvnw -B -ntp verify
java -jar services/customer-service/target/customer-service-0.1.0-SNAPSHOT.jar
```

To enable real profiles, configure Firebase for both gateway and customer service, set the customer database variables, and activate the `local` profile for local HTTP. See [customer profile setup](docs/customer-profiles.md).

Default ports: gateway 8080, customer 8081, banking core 8082, notification 8083, reporting 8084. Gateway upstreams can be overridden using `CUSTOMER_SERVICE_URL`, `BANKING_CORE_URL`, `NOTIFICATION_SERVICE_URL`, and `REPORTING_SERVICE_URL`.

## Stop

```sh
docker compose --profile infra --profile ci down
```

This preserves named volumes. Do not add `-v` unless you intend to erase local data.

## CI

`Jenkinsfile` verifies the Maven reactor and Compose configuration and builds images. Optional GitHub Actions provides independent PR verification. See [Jenkins setup](docs/jenkins.md). Phase 7 adds registry publishing, credentials, deployment and rollback; Phase 1 deliberately has no cloud deployment job.

See [architecture](docs/architecture.md), [API contract](contracts/openapi/platform.yaml), [phase acceptance](docs/phase-1.md), and [decisions](docs/decisions/0001-foundation.md).
