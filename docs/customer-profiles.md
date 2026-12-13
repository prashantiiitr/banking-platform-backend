# Customer profiles

Customer service owns the mapping from a verified Firebase UID to a profile. The browser can create a profile with a display name and update that name using the last version it read. Firebase UID, verified email and roles come from trusted server state; request bodies cannot set them. New profiles receive only the `CUSTOMER` role. There is no endpoint for granting staff or administrator roles.

## Local setup

Profile storage is disabled by default. Start the local PostgreSQL service from the backend repository:

```sh
docker compose --profile infra up -d postgres
```

Configure `CUSTOMER_DATABASE_URL`, `CUSTOMER_DATABASE_USER`, and `CUSTOMER_DATABASE_PASSWORD` for a PostgreSQL user that can use the `customers` schema and run its Flyway migrations. Then set `CUSTOMER_DATA_ENABLED=true`. The default URL targets the local Compose database on port 5433; the database password must be supplied locally and must not be committed. Flyway creates the `customers` schema and the profile, role, and profile-audit tables.

Firebase session verification must also be configured in both gateway and customer service with the same Firebase project. Keep service-account credentials outside the repository. For local HTTP, set `SPRING_PROFILES_ACTIVE=local` for both services; production cookie settings remain Secure by default. The gateway routes `/api/v1/customers/**` to customer service and strips untrusted identity headers. Customer service verifies the session cookie itself.

When profile storage is disabled, customer routes return 503. Once enabled, an authenticated user without a profile receives 404 from `GET /api/v1/customers/me` and can create it with `POST`. Updates use `PUT` with the current `version`; an outdated version returns 409 and leaves the saved profile unchanged. Every write needs a fresh CSRF token from `GET /api/v1/customers/csrf`, along with its cookie and returned header.

The administrator summary reads the current database role on each request. It returns only the customer count. Administrative role assignment and its operational approval process are intentionally not exposed as a self-service API; seed or manage privileged roles through a separately controlled database operation with audit and review.

The migration uses PostgreSQL SQL. Automated profile integration tests run the same Flyway migration against H2 in PostgreSQL compatibility mode, so they do not replace acceptance testing against the actual PostgreSQL container. No KYC, beneficiary, account, balance, or transaction behavior is implemented by this profile slice.
