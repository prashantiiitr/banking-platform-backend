# ADR 0001: bounded microservices, local-first

Status: accepted for Phase 1.

Use Java 21 and Spring Boot 4.0.9 with Spring Cloud 2025.1.4, selected as a compatible release train rather than mixing Boot 4.1 with the 2025.1 gateway train. Versions are explicit in the parent POM. Each of five services deploys independently, but all remain in one backend repository for straightforward refactoring.

Use the Spring Cloud MVC gateway; do not implement a custom proxy. Accounts, ledger and transfers stay in one banking-core service so internal money movement can be atomic. Kafka integration follows after the transactional model is tested.

The React repository stays independent. A Compose overlay runs the frontend web-server container with the backend. Node 22 is the reproducible CI/image baseline. The local machine may use a newer compatible Node release.

Jenkins performs local CI on a dedicated trusted build agent. Do not expose a Docker daemon or mount its socket in the Jenkins controller. Cloud provisioning is not necessary to build or validate Phase 1.

Image tags are version-pinned, but tags can be moved upstream. Record image digests in deployment manifests before cloud release. Dependencies should be reviewed and updated through tested pull requests.
