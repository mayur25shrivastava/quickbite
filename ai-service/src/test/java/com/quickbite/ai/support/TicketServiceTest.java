package com.quickbite.ai.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quickbite.ai.config.AiProperties;
import com.quickbite.ai.rag.OrderClient;
import com.quickbite.ai.rag.OrderLookupException;
import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.TicketCreated;
import com.quickbite.common.events.Topics;
import com.quickbite.common.messaging.OutboxWriter;
import com.quickbite.common.web.ApiException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

class TicketServiceTest {

    private final OrderClient orders = mock(OrderClient.class);
    private final TicketStore store = mock(TicketStore.class);
    private final OutboxWriter outbox = mock(OutboxWriter.class);
    private final TransactionTemplate tx = mock(TransactionTemplate.class);
    private TicketService service;

    private final UUID userId = UUID.randomUUID();

    private static Ticket ticket(UUID id, UUID owner, String status) {
        return new Ticket(id, owner, null, "text", status, null, null, null, null, null, null, null, null, Instant.now(), null, null);
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        doAnswer(invocation -> {
            ((Consumer<TransactionStatus>) invocation.getArgument(0)).accept(null);
            return null;
        }).when(tx).executeWithoutResult(any());
        when(store.find(any())).thenAnswer(i -> Optional.of(ticket(i.getArgument(0), userId, "OPEN")));
        service = new TicketService(orders, store, outbox, tx, new AiProperties());
    }

    private static HttpStatus statusOf(Throwable t) {
        return ((ApiException) t).getStatus();
    }

    @Test
    void aTicketIsStoredAndAnnouncedInOneTransaction() {
        var response = service.create(userId, "Bearer t", "  Where is my order?\u0007  ", null);

        assertThat(response.status()).isEqualTo("OPEN");
        ArgumentCaptor<UUID> id = ArgumentCaptor.forClass(UUID.class);
        verify(store).insert(id.capture(), eq(userId), eq(null), eq("Where is my order?"));
        ArgumentCaptor<EventEnvelope<?>> out = ArgumentCaptor.forClass(EventEnvelope.class);
        verify(outbox).append(eq(Topics.TICKET_CREATED), out.capture());
        assertThat(out.getValue().aggregateId()).isEqualTo(id.getValue().toString());
        assertThat(out.getValue().eventType()).isEqualTo(EventTypes.TICKET_CREATED);
        assertThat(((TicketCreated) out.getValue().payload()).text()).isEqualTo("Where is my order?");
    }

    @Test
    void blankTextIsRejected() {
        assertThatThrownBy(() -> service.create(userId, "Bearer t", "  \u0007 ", null))
                .satisfies(e -> assertThat(statusOf(e)).isEqualTo(HttpStatus.BAD_REQUEST));
        verify(store, never()).insert(any(), any(), any(), anyString());
    }

    @Test
    void tooManyTicketsInAnHourIs429() {
        when(store.countLastHour(userId)).thenReturn(10);

        assertThatThrownBy(() -> service.create(userId, "Bearer t", "hello", null))
                .satisfies(e -> assertThat(statusOf(e)).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
        verify(store, never()).insert(any(), any(), any(), anyString());
        verify(outbox, never()).append(anyString(), any());
    }

    @Test
    void aTicketAboutAnOrderThatIsNotTheCallersIsA404() {
        UUID orderId = UUID.randomUUID();
        when(orders.getOrder("Bearer t", orderId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(userId, "Bearer t", "hello", orderId))
                .satisfies(e -> assertThat(statusOf(e)).isEqualTo(HttpStatus.NOT_FOUND));
        verify(store, never()).insert(any(), any(), any(), anyString());
    }

    @Test
    void aTicketAboutTheCallersOrderKeepsTheOrderId() {
        UUID orderId = UUID.randomUUID();
        when(orders.getOrder("Bearer t", orderId)).thenReturn(Optional.of(new ObjectMapper().createObjectNode()));

        service.create(userId, "Bearer t", "hello", orderId);

        verify(store).insert(any(), eq(userId), eq(orderId), eq("hello"));
    }

    @Test
    void anOrderServiceOutageIs503() {
        UUID orderId = UUID.randomUUID();
        when(orders.getOrder("Bearer t", orderId)).thenThrow(new OrderLookupException("down", null));

        assertThatThrownBy(() -> service.create(userId, "Bearer t", "hello", orderId))
                .satisfies(e -> assertThat(statusOf(e)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    @Test
    void someoneElsesTicketIsA404() {
        UUID id = UUID.randomUUID();
        when(store.find(id)).thenReturn(Optional.of(ticket(id, UUID.randomUUID(), "OPEN")));

        assertThatThrownBy(() -> service.get(userId, id)).satisfies(e -> assertThat(statusOf(e)).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void closingDistinguishesMissingFromWrongState() {
        UUID missing = UUID.randomUUID();
        when(store.find(missing)).thenReturn(Optional.empty());
        UUID open = UUID.randomUUID();

        assertThatThrownBy(() -> service.close(missing, "done")).satisfies(e -> assertThat(statusOf(e)).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> service.close(open, "done")).satisfies(e -> assertThat(statusOf(e)).isEqualTo(HttpStatus.CONFLICT));
        when(store.close(open, "done")).thenReturn(true);
        assertThat(service.close(open, " done ").id()).isEqualTo(open);
    }

    @Test
    void theAdminListDefaultsToHandedOffAndRejectsUnknownStatuses() {
        service.byStatus(null);
        verify(store).findByStatus("HANDED_OFF", 50);
        service.byStatus("closed");
        verify(store).findByStatus("CLOSED", 50);
        assertThatThrownBy(() -> service.byStatus("DONE")).satisfies(e -> assertThat(statusOf(e)).isEqualTo(HttpStatus.BAD_REQUEST));
    }
}
