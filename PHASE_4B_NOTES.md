# Phase 4b notes: Delivery service and the full order lifecycle

Second half of the roadmap's Phase 4 (see PHASE_4_NOTES.md for the saga, payment, retry topics and DLQ).
An order can now travel the whole way: PENDING, CONFIRMED, ASSIGNED, PICKED_UP, DELIVERED.

## Read this first: verification status

Same situation as before: no Maven Central and no Docker in the sandbox, so **none of the Spring code was compiled and
no test was run**. Run `mvn verify` locally and send me any compile or test errors.

| Check | Result |
|---|---|
| New event payloads (`CourierAssigned`, `OrderPickedUp`, `OrderDelivered`) compile in `common-events` | Done (plain JDK, with the other events; the 4b payloads are simple records of the same shape) |
| All 257 Java files parse (JDK parser); imports and package names resolve (manually reviewed the 9 heuristic warnings: all words in strings/comments, no missing import) | Done |
| All `pom.xml` / `.yml` well-formed; `docker-compose.yml` parses; all scripts pass `bash -n` | Done |
| Compile with Spring / Kafka / Mockito / Testcontainers / REST Assured | **Not verified** |
| 23 delivery tests (14 unit, 9 IT), 5 more saga tests, 4 more projector tests and 2 more state-machine tests in order-service, 3 in catalog, 2 in the gateway | **Not run** |
| Flyway `V1__init_delivery_schema.sql` applies; `FOR UPDATE SKIP LOCKED` queries behave as intended | **Not verified** |
| Whole lifecycle across all services (`smoke-phase4b.sh`) | **Not verified** |

### Spots most likely to need a fix on the first build

1. **delivery-service security**: same pattern as order-service (`JwtAuthenticationFilter`, `RestAuthHandlers`). A missing bean at startup points to `app.jwt.secret` not being set.
2. **`DeliveryApiIT` shares one database across tests**: each test resets availability in `@BeforeEach`; if a test is flaky, look for an available courier left over from another test.
3. **Out-of-order delivery events in order-service**: `OrderSagaService.onDeliveryStep` throws on purpose when an event arrives too early; this appears as a retry (5 s later) in the logs, not as a bug.
4. Catalog `StockSagaServiceTest` now also covers `OrderDelivered` (commit).
5. Docker 29+ vs Testcontainers: see Phase 1 notes.

## What was built

- **common-events**: `CourierAssigned`, `OrderPickedUp`, `OrderDelivered` (topics and type names already existed).
- **delivery-service** (:8085, own database `delivery_db`, JWT with role COURIER):
  - Consumes `OrderConfirmed`: creates the delivery and gives it to the available courier who has been idle the longest (`FOR UPDATE SKIP LOCKED`); if nobody is available it waits as UNASSIGNED.
  - `PUT /api/delivery/couriers/me` `{name, available}`: courier registers / goes online or offline. Going online takes the oldest waiting delivery.
  - `GET /api/delivery/couriers/me/current`: current job or 204.
  - `POST /api/delivery/orders/{orderId}/pickup` and `/deliver`: only the assigned courier (others get 404); repeating a call is harmless; deliver before pickup is 409. Delivering frees the courier and hands them the next waiting delivery.
  - Publishes `CourierAssigned`, `OrderPickedUp`, `OrderDelivered` through the outbox.
- **order-service**: new status ASSIGNED; state machine is CONFIRMED to ASSIGNED, ASSIGNED to PICKED_UP, PICKED_UP to DELIVERED. The saga step applies the three delivery events; the read model projects them and only ever moves **forward** (so a late or duplicate event cannot move an order back).
- **catalog-service**: consumes `OrderDelivered` and commits the stock (reserved stock becomes sold).
- **api-gateway**: route `/api/delivery/**`.
- `docker-compose.yml`: `delivery-service`, and the gateway now gets `ORDER_SERVICE_URL` and `DELIVERY_SERVICE_URL`. `scripts/smoke-phase4b.sh`.

**Bug fixed from Phase 3:** the compose file had put `ORDER_SERVICE_URL` into the order-service block instead of the gateway block, so in Docker the gateway would have routed `/api/orders` to localhost. Fixed now. (Running the services directly with `mvn` was not affected.)

## How to run

```bash
# everything in containers
docker compose --profile apps up -d --build
INTERNAL_API_KEY=<from .env> ./scripts/smoke-phase4.sh    # the saga
INTERNAL_API_KEY=<from .env> ./scripts/smoke-phase4b.sh   # delivery
# or services one by one: mvn -pl delivery-service spring-boot:run
```

Register a courier with `"role":"COURIER"` through `/api/auth/register`. Tests: `mvn test`, `mvn verify` (needs Docker).

## Design decisions

| Decision | Why | Trade-off |
|---|---|---|
| Courier chosen by "idle the longest", not "nearest" | Nearest needs locations that nobody has yet (restaurant and courier coordinates arrive with live tracking) | Not geographically smart; the choice is isolated in `CourierStore.lockNextAvailable()` so it is easy to replace |
| `FOR UPDATE SKIP LOCKED` for couriers and waiting deliveries | Two orders confirmed at the same moment take two different couriers without blocking each other | Strict first-come-first-served among simultaneous orders is not guaranteed |
| Waiting deliveries are assigned when a courier becomes available (online or finished) | No polling job, no timers | A delivery can wait forever if no courier ever appears (no timeout/escalation yet) |
| The delivery service owns the delivery steps; the order service only follows | One source of truth per fact | The order status trails the delivery status by an event hop |
| Delivery events may overtake each other (3 topics): order write side retries too-early events, ignores late/duplicate ones | Correct without relying on cross-topic ordering | A retry costs 5 s |
| Read model moves forward only (CONFIRMED, ASSIGNED, PICKED_UP, DELIVERED) | Late or duplicate events cannot move a view backwards | A genuinely wrong forward event cannot be undone from events alone |
| Stock committed on `OrderDelivered` | Reservation is only turned into a sale once the order is fulfilled | Stock stays "reserved" for the whole delivery time |
| Pickup/deliver are idempotent | Mobile couriers retry on bad networks | None |

## Interview talking points

- **Event-carried state transfer across a three-topic lifecycle** and why out-of-order arrival is normal; the "retry if too early, ignore if late" rule.
- **Row-level locking in the database** (`SKIP LOCKED`) as a work-queue / assignment mechanism instead of a distributed lock.
- **Single source of truth**: delivery owns delivery state; order status is a downstream projection of it.
- **Idempotent commands** for flaky clients.
- **Why "nearest courier" was deferred** and what data it needs.

## Known limitations

- No cancellation after CONFIRMED (customers cancel only PENDING orders), so the delivery service ignores `OrderCancelled` and there is no courier-side cancel or "courier did not show up" handling.
- No timeout for a delivery that never gets a courier or is never picked up (Phase 5 orchestration and timeouts).
- Courier locations, ETA updates and live tracking are not part of this phase.
- The stock-reserved leak after a cancel race (see PHASE_4_NOTES.md) is still there.
- Couriers must register themselves through the API; there is no admin tool or seed data for couriers.
