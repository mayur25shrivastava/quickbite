# Phase 1 notes: Foundation, Auth, Gateway

## Read this first: verification status

The sandbox this phase was written in cannot reach Maven Central and has no Docker daemon, so **the project was
never compiled and none of the tests were run**. What was checked is listed honestly below. Expect to fix a few
small compile or wiring errors on your first build; paste them to me and I will fix them before Phase 2.

| Check | Result |
|---|---|
| All 51 Java files parse (syntax only, JDK parser, `--release 21`) | Done, 0 errors |
| Every `com.quickbite` import resolves to a real file; package names match folders | Done, 0 problems |
| All 5 `pom.xml` and 5 `.yml` files are well-formed | Done |
| `smoke-phase1.sh` and `init-databases.sh` pass `bash -n` | Done |
| `EventEnvelope`, `Topics` and `TokenHasher` compiled and run with 11 assertions (they need no libraries) | Done, all pass (including the SHA-256 test vector) |
| Smoke script's JSON token extraction | Done, works on a sample response |
| Compile with Spring / jjwt / Hibernate | **Not verified** |
| 80 tests (unit + integration) | **Not run** |
| Flyway migration applies; Hibernate `ddl-auto: validate` accepts the entities | **Not verified** |
| Spring Security filter chain, 401/403 behaviour | **Not verified** |
| Gateway routing, JWT filter, CORS | **Not verified** |
| `docker compose up`, Dockerfiles, Kafka and Postgres init | **Not verified** |
| `scripts/smoke-phase1.sh` against running services | **Not verified** |

### Spots most likely to need a fix on the first build

1. **Docker too new for Testcontainers.** If `AuthControllerIT` fails with something like
   *"client version 1.xx is too old. Minimum supported API version is 1.44"*, your Docker Engine (29+) is newer than
   the Testcontainers version Spring Boot manages. Add a newer `<testcontainers.version>` to the parent `pom.xml`
   properties (check the Testcontainers release notes for Docker 29 support) and re-run.
2. **CORS preflight tests** in `GatewaySecurityIT` (the two `cors...` tests). Spring Cloud Gateway's CORS behaviour
   is the part I am least sure of without running it. If only these fail, the gateway itself is probably fine.
3. **Hibernate schema validation** (`ddl-auto: validate`). If startup fails with a "wrong column type" message, the
   entity and `V1__init_auth_schema.sql` disagree on one column; the message names it.
4. **Structured JSON logging** (`application-docker.yml`, Spring Boot 3.4 feature) is only active with the `docker` profile.

## What was built

- **Parent POM**: Spring Boot 3.4.5, Spring Cloud 2024.0.1, Java 21, jjwt 0.12.6; failsafe runs `*IT` tests on `mvn verify`.
- **common-events**: `EventEnvelope<T>` (eventId, eventType, version, occurredAt, correlationId, causationId,
  aggregateId, producer, payload) and `Topics` (the 21 topic names from the roadmap, plus retry/DLQ name helpers).
- **common-web**: `GlobalExceptionHandler` (RFC 7807 problem+json for validation, malformed JSON, `ApiException`,
  unexpected errors without leaking internals), `CorrelationIdFilter`, and an auto-configuration that registers both.
- **auth-service**: register / login / refresh / me, BCrypt, HS256 JWT access tokens (15 min), opaque refresh tokens
  (7 days) stored hashed, roles, Flyway schema, optional bootstrap admin, 401/403 as problem+json.
- **api-gateway**: route `/api/auth/**` to auth-service, JWT verification, public-endpoint allow-list,
  identity headers for downstream services, correlation ids, CORS.
- **Infra**: `docker-compose.yml` (Postgres with pgvector and one database per service, Redis, Kafka KRaft),
  `.env.example`, Dockerfiles for both services.

## How to run and test

See the [README](README.md). In short: `cp .env.example .env`, `docker compose up -d postgres redis kafka`,
`mvn clean install`, load `.env`, start both services, run `./scripts/smoke-phase1.sh`.

Test inventory (80 tests):

| Test class | Type | Count | Needs Docker |
|---|---|---|---|
| `EventEnvelopeTest`, `TopicsTest` | unit | 6 | no |
| `CorrelationIdFilterTest`, `GlobalExceptionHandlerTest` | unit (MockMvc standalone) | 8 | no |
| `JwtServiceTest`, `TokenHasherTest`, `AuthServiceTest` | unit | 22 | no |
| `JwtVerifierTest`, `PublicEndpointsTest` | unit | 15 | no |
| `AuthControllerIT` | integration (real HTTP + real PostgreSQL) | 16 | **yes** |
| `GatewaySecurityIT` | integration (real gateway + fake downstream) | 13 | no |

## Acceptance criteria from the roadmap, and where they are proven

| Criterion | Proven by |
|---|---|
| Register, login, call a protected endpoint with a token: 200 | `AuthControllerIT.meReturnsTheCurrentUser...`, `GatewaySecurityIT.validTokenReachesDownstream...`, smoke script |
| No token or expired token: 401 | `AuthControllerIT.meWithoutToken...`, `GatewaySecurityIT.expiredTokenIs401`, `JwtServiceTest.tokenIsRejectedAfterItExpires` |
| Wrong role: 403 | `AuthControllerIT.adminEndpointIs403ForACustomer...`, smoke script |
| Reusing an old refresh token is rejected | `AuthControllerIT.refreshIssuesNewTokens...`, `reusingAnOldRefreshToken...`, `AuthServiceTest` |
| Passwords never logged or returned | `AuthControllerIT.registerCreatesACustomerAndNeverReturnsPasswordData`; DTO `toString()` overrides mask secrets |

## Design decisions (and why)

- **Gateway authenticates, services authorize.** The gateway answers "who are you?" (valid token or 401) and forwards
  `X-User-Id` / `X-User-Roles`. Each service decides "may you do this?" for its own resources. The `Authorization`
  header is also forwarded, so a service can still verify the token itself (defence in depth).
- **The gateway strips `X-User-Id` / `X-User-Roles` from every incoming request**, including public ones. Without
  this a client could send `X-User-Roles: ADMIN` to a service that trusts those headers.
- **Public endpoints are an exact allow-list that fails closed.** `POST /api/auth/login/` (trailing slash) is
  treated as protected, not public.
- **Refresh tokens are opaque random values stored as SHA-256 hashes.** A database leak does not reveal usable
  tokens. A fast hash is fine here (unlike passwords) because the input is 256 bits of randomness.
- **Rotation with reuse detection.** Each refresh token works once. Presenting an already-used token revokes the
  user's whole active token family, because the likeliest explanation is theft.
- **`@Transactional(noRollbackFor = ApiException.class)` on `refresh`.** The reuse path revokes tokens and then
  throws; without this the exception would roll back the revocation and the protection would silently do nothing.
- **Pessimistic row lock on the refresh token lookup** so two simultaneous refreshes with the same token cannot both
  succeed.
- **Same 401 for "unknown email" and "wrong password"**, and a dummy BCrypt comparison for unknown emails so response
  time does not reveal which emails are registered.
- **Password limit of 72 characters** because BCrypt silently ignores anything beyond 72 bytes.
- **Emails are lower-cased and have a unique index**, so duplicates are caught even when two registrations race.
- **`JwtAuthenticationFilter` is deliberately not a Spring bean.** A servlet `Filter` bean is also registered in the
  servlet container, runs twice, and its authentication is wiped by Spring Security. `SecurityConfig` adds it to the
  chain explicitly.
- **HS256 with a shared secret** is the simplest option for Phase 1. See the talking points for the alternative.
- **The gateway is reactive (WebFlux); the other services are servlet-based.** The gateway therefore cannot use
  `common-web`; it has its own small filter and verifier. This is also why `common-web` is a separate module.
- **Database per service from day one.** One Postgres server, eight databases, created by `infra/postgres/init-databases.sh`.

## Interview talking points

- *"How does authentication work across services?"* The gateway verifies the JWT once at the edge and passes identity
  as trusted headers; services re-check roles for their own resources. Walk through why the gateway strips the headers.
- *"How do refresh tokens work, and what if one is stolen?"* Rotation, hashed storage, reuse detection that revokes the
  whole family. Mention the `noRollbackFor` gotcha as an example of a bug that tests must cover.
- *"HS256 vs RS256?"* HS256 means the gateway and every service hold the signing secret, so any of them could mint
  tokens. RS256/ES256 with a JWKS endpoint lets only auth-service sign while everyone else verifies with a public key.
  This is a known simplification here and a natural upgrade.
- *"Why not just use sessions?"* Stateless tokens let the gateway and services verify without calling auth-service on
  every request; the cost is that revoking an access token is hard, which is why access tokens are short (15 min).
- *"Why a gateway at all?"* One place for authentication, CORS, correlation ids and (Phase 5) rate limiting, and
  clients need one URL. The cost is an extra hop and a component that must stay highly available.
- *"Why microservices for this?"* Honest answer: a modular monolith would often be the better product choice; this
  project uses microservices to demonstrate distributed-systems patterns (outbox, saga, CQRS).

## Known limitations (deliberate, for later phases)

- No rate limiting on login yet (Phase 5 adds gateway rate limiting).
- No email verification, password reset, or account lockout.
- Access tokens cannot be revoked before they expire (15 minutes).
- The auth-service does not publish `UserRegistered` yet; the outbox pattern arrives in Phase 3.
- Redis and Kafka are started by compose but not used until later phases.
- Logging is plain text locally and JSON with the `docker` profile; centralised logging arrives in Phase 7.

## Next: Phase 2

Catalog service: restaurants and menus, Redis cache-aside with stampede protection, and inventory reservation using a
Redis distributed lock plus optimistic locking.
