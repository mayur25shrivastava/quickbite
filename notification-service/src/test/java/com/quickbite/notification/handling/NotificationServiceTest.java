package com.quickbite.notification.handling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.quickbite.common.events.CourierAssigned;
import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventJson;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.OrderCancelled;
import com.quickbite.common.events.OrderConfirmed;
import com.quickbite.common.events.OrderCreated;
import com.quickbite.common.events.PaymentFailed;
import com.quickbite.common.events.PaymentRefunded;
import com.quickbite.common.messaging.PoisonMessageException;
import com.quickbite.common.messaging.ProcessedEvents;
import com.quickbite.notification.store.Channel;
import com.quickbite.notification.store.Notification;
import com.quickbite.notification.store.NotificationStore;
import com.quickbite.notification.store.Recipient;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class NotificationServiceTest {

    private static class PassThroughTx extends TransactionTemplate {
        @Override
        public <T> T execute(TransactionCallback<T> action) {
            return action.doInTransaction(null);
        }
    }

    private static final UUID ORDER = UUID.randomUUID();
    private static final UUID CUSTOMER = UUID.randomUUID();

    @Mock
    private NotificationStore store;

    @Mock
    private ProcessedEvents processed;

    private NotificationService service;

    @BeforeEach
    void setUp() {
        service = new NotificationService(store, new NotificationTemplates(), processed, new PassThroughTx());
        when(processed.markProcessed(anyString(), any())).thenReturn(true);
        when(store.insertPending(any(), anyString())).thenReturn(true);
        when(store.findRecipient(ORDER)).thenReturn(Optional.of(
                new Recipient(ORDER, CUSTOMER, "Napoli", new BigDecimal("498.00"), "INR")));
    }

    private static <T> String json(String type, T payload) {
        return EventJson.toJson(EventEnvelope.of(type, ORDER.toString(), "test", "corr-1", null, payload));
    }

    private List<Notification> storedNotifications(int expected) {
        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(store, times(expected)).insertPending(captor.capture(), anyString());
        return captor.getAllValues();
    }

    @Test
    void orderCreatedRemembersTheRecipientAndSendsAPushOnly() {
        service.handle(json(EventTypes.ORDER_CREATED, new OrderCreated(ORDER, CUSTOMER, UUID.randomUUID(), "Napoli",
                List.of(new OrderCreated.Item(UUID.randomUUID(), "Pizza", 2, new BigDecimal("249.00"))),
                new BigDecimal("498.00"), "INR", "addr", "tok_success")));

        ArgumentCaptor<Recipient> recipient = ArgumentCaptor.forClass(Recipient.class);
        verify(store).saveRecipient(recipient.capture());
        assertThat(recipient.getValue().customerId()).isEqualTo(CUSTOMER);
        List<Notification> sent = storedNotifications(1);
        assertThat(sent.get(0).channel()).isEqualTo(Channel.PUSH);
        assertThat(sent.get(0).type()).isEqualTo("ORDER_PLACED");
        assertThat(sent.get(0).userId()).isEqualTo(CUSTOMER);
    }

    @Test
    void orderConfirmedSendsEmailAndPushWithTheBusinessDedupeKey() {
        service.handle(json(EventTypes.ORDER_CONFIRMED,
                new OrderConfirmed(ORDER, CUSTOMER, UUID.randomUUID(), Instant.parse("2026-01-01T12:45:00Z"))));

        List<Notification> sent = storedNotifications(2);
        assertThat(sent).extracting(Notification::channel).containsExactly(Channel.EMAIL, Channel.PUSH);
        assertThat(sent.get(0).body()).contains("12:45 UTC");
        verify(store, times(2)).insertPending(any(), org.mockito.ArgumentMatchers.eq(ORDER + ":ORDER_CONFIRMED"));
    }

    @Test
    void anEventSeenBeforeDoesNothing() {
        when(processed.markProcessed(anyString(), any())).thenReturn(false);

        service.handle(json(EventTypes.PAYMENT_FAILED, new PaymentFailed(ORDER, "CARD_DECLINED")));

        verify(store, never()).insertPending(any(), anyString());
    }

    @Test
    void aSecondEventSayingTheSameThingStoresNothingNew() {
        when(store.insertPending(any(), anyString())).thenReturn(false);   // rows for this order+kind already exist

        service.handle(json(EventTypes.ORDER_CANCELLED, new OrderCancelled(ORDER, CUSTOMER, "late", Instant.now())));

        verify(store, times(2)).insertPending(any(), anyString());   // tried, skipped by the unique key: no exception
    }

    @Test
    void eventForAnUnknownOrderThrowsSoTheRetryTopicTriesLater() {
        UUID other = UUID.randomUUID();
        when(store.findRecipient(other)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.handle(json(EventTypes.PAYMENT_FAILED, new PaymentFailed(other, "x"))))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void refundOfNothingIsNotAnnouncedButIsRemembered() {
        service.handle(json(EventTypes.PAYMENT_REFUNDED, new PaymentRefunded(ORDER, null, BigDecimal.ZERO)));

        verify(store, never()).insertPending(any(), anyString());
        verify(processed).markProcessed(anyString(), any());
    }

    @Test
    void realRefundIsAnnouncedByEmail() {
        service.handle(json(EventTypes.PAYMENT_REFUNDED, new PaymentRefunded(ORDER, UUID.randomUUID(), new BigDecimal("498.00"))));

        List<Notification> sent = storedNotifications(1);
        assertThat(sent.get(0).channel()).isEqualTo(Channel.EMAIL);
        assertThat(sent.get(0).body()).contains("498.00 INR");
    }

    @Test
    void courierAssignedMentionsTheCourier() {
        service.handle(json(EventTypes.COURIER_ASSIGNED,
                new CourierAssigned(ORDER, UUID.randomUUID(), "Ravi", Instant.parse("2026-01-01T12:45:00Z"))));

        assertThat(storedNotifications(1).get(0).body()).contains("Ravi");
    }

    @Test
    void garbageIsAPoisonMessage() {
        assertThatThrownBy(() -> service.handle("{nope")).isInstanceOf(PoisonMessageException.class);
    }

    @Test
    void unknownEventTypesAreIgnored() {
        service.handle(EventJson.toJson(EventEnvelope.of("SomethingElse", ORDER.toString(), "x", null, null, Map.of("a", 1))));

        verify(store, never()).insertPending(any(), anyString());
    }
}
