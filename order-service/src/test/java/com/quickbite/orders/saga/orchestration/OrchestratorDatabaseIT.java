package com.quickbite.orders.saga.orchestration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventJson;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.OrderCreated;
import com.quickbite.common.events.PaymentCompleted;
import com.quickbite.common.events.StockReserved;
import com.quickbite.common.messaging.OutboxWriter;
import com.quickbite.common.messaging.ProcessedEvents;
import com.quickbite.orders.config.SagaProperties;
import com.quickbite.orders.domain.Order;
import com.quickbite.orders.domain.OrderItem;
import com.quickbite.orders.domain.OrderRepository;
import com.quickbite.orders.domain.OrderStatus;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * The orchestrator's SQL against a real PostgreSQL (Testcontainers; needs Docker): the Flyway migration, the saga
 * repository ({@code FOR UPDATE}, {@code ON CONFLICT}, deadlines) and the commands written to the real outbox table.
 *
 * <p>Deliberately NOT a Spring Boot test: it uses its own database container and starts no Kafka listeners, so it cannot
 * disturb the other integration tests, which run the service in the default (choreography) mode. The Kafka wiring of
 * orchestration mode is checked by scripts/smoke-phase5b.sh against the running stack.
 *
 * <p>Runs under {@code mvn verify}.
 */
class OrchestratorDatabaseIT {

    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");
    private static JdbcTemplate jdbc;
    private static JdbcSagaRepository repository;
    private static TransactionTemplate tx;

    @BeforeAll
    static void start() {
        POSTGRES.start();
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
        jdbc = new JdbcTemplate(dataSource);
        repository = new JdbcSagaRepository(jdbc);
        tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    }

    @AfterAll
    static void stop() {
        POSTGRES.stop();
    }

    private static SagaInstance saga(UUID orderId, SagaState state, Instant deadline) {
        Instant now = Instant.now();
        return new SagaInstance(orderId, state, UUID.randomUUID(), new BigDecimal("249.00"), "INR", "tok_success",
                "corr-1", 0, deadline, now, now);
    }

    @Test
    void insertIfAbsentCreatesOnceAndReadsBackEveryField() {
        UUID orderId = UUID.randomUUID();
        SagaInstance original = saga(orderId, SagaState.STOCK_PENDING, Instant.now().plusSeconds(60));

        assertThat(repository.insertIfAbsent(original)).isTrue();
        assertThat(repository.insertIfAbsent(original)).isFalse();

        SagaInstance read = tx.execute(status -> repository.lock(orderId).orElseThrow());
        assertThat(read.state()).isEqualTo(SagaState.STOCK_PENDING);
        assertThat(read.customerId()).isEqualTo(original.customerId());
        assertThat(read.totalAmount()).isEqualByComparingTo("249.00");
        assertThat(read.currency()).isEqualTo("INR");
        assertThat(read.paymentMethod()).isEqualTo("tok_success");
        assertThat(read.correlationId()).isEqualTo("corr-1");
        assertThat(read.deadline()).isNotNull();
    }

    @Test
void lockOfAnUnknownOrderIsEmpty() {
    Optional<SagaInstance> found = tx.execute(status -> repository.lock(UUID.randomUUID()));
    assertThat(found).isEmpty();
}

    @Test
    void updateChangesStateAttemptsAndDeadline() {
        UUID orderId = UUID.randomUUID();
        SagaInstance original = saga(orderId, SagaState.RELEASE_PENDING, Instant.now().plusSeconds(60));
        repository.insertIfAbsent(original);

        tx.executeWithoutResult(status -> {
            SagaInstance locked = repository.lock(orderId).orElseThrow();
            repository.update(locked.retry(Instant.now().plusSeconds(120), Instant.now()));
            repository.update(repository.lock(orderId).orElseThrow().moveTo(SagaState.CANCELLED, null, Instant.now()));
        });

        SagaInstance read = tx.execute(status -> repository.lock(orderId).orElseThrow());
        assertThat(read.state()).isEqualTo(SagaState.CANCELLED);
        assertThat(read.deadline()).isNull();   // finished sagas have no deadline
    }

    @Test
    void findTimedOutReturnsOnlyWaitingSagasWhoseDeadlinePassed() {
        UUID overdue = UUID.randomUUID();
        UUID notYet = UUID.randomUUID();
        UUID finished = UUID.randomUUID();
        repository.insertIfAbsent(saga(overdue, SagaState.PAYMENT_PENDING, Instant.now().minusSeconds(30)));
        repository.insertIfAbsent(saga(notYet, SagaState.PAYMENT_PENDING, Instant.now().plusSeconds(300)));
        repository.insertIfAbsent(saga(finished, SagaState.COMPLETED, null));

        List<UUID> due = repository.findTimedOut(Instant.now(), 100);

        assertThat(due).contains(overdue).doesNotContain(notYet, finished);
    }

    @Test
    void theHappyPathRunsThroughTheRealTablesAndWritesTheCommandsToTheOutbox() {
        Order order = Order.place(UUID.randomUUID(), UUID.randomUUID(), "Napoli",
                List.of(new OrderItem(UUID.randomUUID(), "Pizza", 1, new BigDecimal("249.00"))),
                "INR", "addr", Instant.now());
        OrderRepository orders = mock(OrderRepository.class);
        when(orders.findById(any())).thenReturn(Optional.of(order));
        SagaOrchestrator orchestrator = new SagaOrchestrator(repository, orders, new OutboxWriter(jdbc),
                new ProcessedEvents(jdbc), tx, new SagaProperties(Duration.ofSeconds(60), 5));
        UUID id = order.getId();

        orchestrator.handle(json(EventTypes.ORDER_CREATED, id, new OrderCreated(id, order.getCustomerId(),
                order.getRestaurantId(), "Napoli",
                List.of(new OrderCreated.Item(UUID.randomUUID(), "Pizza", 1, new BigDecimal("249.00"))),
                new BigDecimal("249.00"), "INR", "addr", "tok_success")));
        orchestrator.handle(json(EventTypes.STOCK_RESERVED, id, new StockReserved(id, List.of())));
        orchestrator.handle(json(EventTypes.PAYMENT_COMPLETED, id,
                new PaymentCompleted(id, UUID.randomUUID(), new BigDecimal("249.00"), "tok_success")));

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(tx.execute(status -> repository.lock(id).orElseThrow()).state()).isEqualTo(SagaState.COMPLETED);
        List<String> events = jdbc.queryForList(
                "SELECT event_type FROM outbox_events WHERE partition_key = ? ORDER BY seq", String.class, id.toString());
        assertThat(events).containsExactly(
                EventTypes.RESERVE_STOCK, EventTypes.CHARGE_PAYMENT, EventTypes.ORDER_CONFIRMED);
    }

    private static <T> String json(String type, UUID orderId, T payload) {
        return EventJson.toJson(EventEnvelope.of(type, orderId.toString(), "test", "corr-1", null, payload));
    }
}
