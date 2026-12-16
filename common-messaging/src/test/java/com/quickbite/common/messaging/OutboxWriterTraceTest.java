package com.quickbite.common.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.StockReleased;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** The outbox row remembers which trace it belongs to (the last SQL parameter is the traceparent). */
class OutboxWriterTraceTest {

    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final String SPAN_ID = "00f067aa0ba902b7";

    /** A JdbcTemplate that only records the INSERT instead of running it. */
    static class RecordingJdbc extends JdbcTemplate {
        String sql;
        Object[] args;

        @Override
        public int update(String sql, Object... args) {
            this.sql = sql;
            this.args = args;
            return 1;
        }
    }

    private final RecordingJdbc jdbc = new RecordingJdbc();
    private final EventEnvelope<StockReleased> event = EventEnvelope.of(
            EventTypes.STOCK_RELEASED, "order-1", "catalog-service", "corr-1", null,
            new StockReleased(UUID.randomUUID(), "test"));

    @BeforeEach
    void pretendToBeInATransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
    }

    @AfterEach
    void clear() {
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    @Test
    void storesTheTraceparentOfTheActiveSpan() {
        Tracer tracer = mock(Tracer.class);
        Span span = mock(Span.class);
        TraceContext context = mock(TraceContext.class);
        when(tracer.currentSpan()).thenReturn(span);
        when(span.context()).thenReturn(context);
        when(context.traceId()).thenReturn(TRACE_ID);
        when(context.spanId()).thenReturn(SPAN_ID);
        when(context.sampled()).thenReturn(true);

        new OutboxWriter(jdbc, tracer).append("topic", event);

        assertThat(jdbc.sql).contains("traceparent");
        assertThat(jdbc.args).hasSize(8);
        assertThat(jdbc.args[7]).isEqualTo("00-" + TRACE_ID + "-" + SPAN_ID + "-01");
    }

    @Test
    void storesNullWhenNothingIsTraced() {
        Tracer tracer = mock(Tracer.class);
        when(tracer.currentSpan()).thenReturn(null);

        new OutboxWriter(jdbc, tracer).append("topic", event);

        assertThat(jdbc.args[7]).isNull();
    }

    @Test
    void worksWithoutATracerAtAll() {
        new OutboxWriter(jdbc).append("topic", event);

        assertThat(jdbc.args).hasSize(8);
        assertThat(jdbc.args[7]).isNull();
    }
}
