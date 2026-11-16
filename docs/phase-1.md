# Phase 1 acceptance

Deliverables:
- Two local Git repositories, backend Maven reactor, React TypeScript application.
- Five independently packaged service skeletons and gateway metadata routes.
- Default-deny security and bounded health disclosure.
- Reproducible build scripts, versioned dependencies, Dockerfiles and Compose.
- Optional PostgreSQL/Kafka/Redis local infrastructure and Jenkins controller profile.
- Jenkins CI definitions and optional GitHub Actions verification.
- Architecture, ownership, security baseline and run instructions.

Required evidence: backend tests, frontend typecheck/tests/build, gateway smoke test, container builds and health checks where Docker is available. Record actual results in `validation.md`.

External setup is tracked separately: remote GitHub repository creation/push, Jenkins administrator/agent enrollment and first UI-triggered job. Do not claim those completed based on local build success. No cloud services or billing changes are needed for this phase.
