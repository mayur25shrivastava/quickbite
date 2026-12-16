# Phase 10b notes: Kubernetes manifests and k6 load tests

## Goal
Run the whole system on Kubernetes with sensible production habits, and have repeatable load tests that produce the numbers for the resume.

## What was built
- `deploy/k8s/base/` (17 files): namespace, ConfigMap, PostgreSQL + Redis + Kafka, 9 Spring Boot services, frontend, 4 autoscalers. Kustomize, no Helm.
- `deploy/k8s/overlays/local/`: images tagged `local`, smaller requests for a laptop. `deploy/k8s/secrets.env.example`, `deploy/k8s/README.md` (kind walkthrough, decisions, gaps).
- `scripts/gen_k8s.py` (writes `base/`, YAML is committed) and `scripts/validate_k8s.py` (consistency checks, see below).
- `loadtest/`: `lib.js`, `smoke.js`, `browse.js`, `order.js`, `mixed.js`, `README.md`, `RESULTS.md` (empty template on purpose).

## How to run
See `deploy/k8s/README.md` (kind, 4 commands after building images) and `loadtest/README.md` (turn off the gateway rate limiter first).

## Design decisions
- **Generator for nine near-identical Deployments, committed output.** Reviewers read plain YAML; drift between services is impossible.
- **Per-key env wiring, no `envFrom`**: least privilege and visible dependencies. Secrets are not in the repo (kubectl secret or a secret manager).
- **Spring Boot readiness/liveness groups + a startup probe** (4 minutes) so slow Flyway/Kafka starts do not get killed. Init container waits for dependencies.
- **Hardened pods**: non-root numeric uid (named users cannot be verified by `runAsNonRoot`), read-only root FS with `/tmp` emptyDir, no capabilities, seccomp, no service-account token.
- **Memory limit but no CPU limit**; JVM heap = 75% of the limit.
- **HPA only where scaling is safe** (gateway, catalog, order, ai) and no `replicas:` on those Deployments so `apply` does not reset the count. Safe because of earlier phases: outbox `SKIP LOCKED`, per-instance SSE hubs, shared Redis state.
- **Kafka headless Service with `publishNotReadyAddresses`** and `enableServiceLinks: false` (a Service named kafka injects `KAFKA_PORT`).
- **k6 open model (arrival rate)** with `dropped_iterations == 0` as a threshold, so a saturated load generator cannot pass as a fast system. Per-endpoint thresholds through request tags. Data prepared in `setup()`, each virtual user uses its own customer so per-user limits behave realistically.

## Interview points
- Why p95/p99 and not averages; open vs closed workload models (coordinated omission); why the rate limiter must be off for a load test but on in production.
- 201 on order creation says nothing about the saga: measure Kafka lag and final order statuses as well.
- Liveness vs readiness vs startup probes, and what goes wrong when liveness checks a dependency.
- Why PostgreSQL and Kafka are not production-grade here and what you would use instead (operators, managed services).
- Why scaling consumers past the partition count does nothing.

## Verified / not verified
| Item | Status |
|---|---|
| `kustomize build` for base and overlay (v5.5.0) | verified |
| `kubeconform -strict` against the Kubernetes 1.31 schemas: 66 resources valid | verified |
| `validate_k8s.py`: selectors, Service ports, probe ports, ConfigMap/Secret keys, service DNS names in env and init containers, SAGA_MODE source, HPA targets | verified, OK |
| k6 scripts (v0.57.0) run and pass their checks and thresholds | verified against a throwaway fake gateway only |
| Real load numbers | NOT measured (no running stack here); `loadtest/RESULTS.md` is an empty template |
| Applying the manifests to a real cluster (kind), pods becoming Ready | NOT verified |
| Read-only root filesystem and uid 10001 working with the Spring images | NOT verified: if a pod fails with a permission error, check writable paths first |
| Postgres init script and Kafka KRaft settings in the pods | NOT verified (mirrors docker-compose, adapted) |
| Autoscaling behaviour | NOT verified (needs metrics-server) |
| The Java services themselves (`mvn verify`) | NOT built, as in every backend phase |

## Known gaps
No Ingress/TLS/NetworkPolicy/PodDisruptionBudget, single-replica PostgreSQL and Kafka, no observability stack in the cluster, frontend needs the gateway URL at build time, k6 not wired into CI, no soak or spike scenario.
