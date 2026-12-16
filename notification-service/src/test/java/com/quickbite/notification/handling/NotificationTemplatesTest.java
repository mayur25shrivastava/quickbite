package com.quickbite.notification.handling;

import static org.assertj.core.api.Assertions.assertThat;

import com.quickbite.notification.handling.NotificationTemplates.Content;
import com.quickbite.notification.handling.NotificationTemplates.Details;
import com.quickbite.notification.store.Channel;
import com.quickbite.notification.store.Recipient;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class NotificationTemplatesTest {

    private final NotificationTemplates templates = new NotificationTemplates();
    private final UUID orderId = UUID.fromString("12345678-aaaa-bbbb-cccc-1234567890ab");
    private final Recipient order = new Recipient(orderId, UUID.randomUUID(), "Napoli", new BigDecimal("498.00"), "INR");

    @Test
    void everyKindRendersAndMentionsTheOrderReference() {
        for (NotificationKind kind : NotificationKind.values()) {
            Content content = templates.render(kind, order, Details.none());

            assertThat(content.title()).as(kind.name()).isNotBlank();
            assertThat(content.body()).as(kind.name()).isNotBlank();
        }
        assertThat(templates.render(NotificationKind.ORDER_DELIVERED, order, Details.none()).body()).contains("#12345678");
    }

    @Test
    void placedShowsRestaurantAndTotal() {
        Content content = templates.render(NotificationKind.ORDER_PLACED, order, Details.none());

        assertThat(content.body()).contains("Napoli").contains("498.00 INR");
    }

    @Test
    void confirmedShowsTheEtaInUtc() {
        Content content = templates.render(NotificationKind.ORDER_CONFIRMED, order,
                Details.eta(Instant.parse("2026-01-01T12:45:00Z")));

        assertThat(content.body()).contains("12:45 UTC");
    }

    @Test
    void reasonsAreIncludedWhenGivenAndOmittedWhenNot() {
        assertThat(templates.render(NotificationKind.ORDER_CANCELLED, order, Details.reason("Payment failed")).body())
                .contains("cancelled: Payment failed.");
        assertThat(templates.render(NotificationKind.ORDER_CANCELLED, order, Details.reason(null)).body())
                .endsWith("was cancelled.");
    }

    @Test
    void courierMessageNamesTheCourier() {
        Content content = templates.render(NotificationKind.COURIER_ASSIGNED, order,
                Details.courier("Ravi", Instant.parse("2026-01-01T12:45:00Z")));

        assertThat(content.body()).contains("Ravi").contains("12:45 UTC");
    }

    @Test
    void channelsPerKind() {
        assertThat(NotificationKind.ORDER_CONFIRMED.channels()).containsExactly(Channel.EMAIL, Channel.PUSH);
        assertThat(NotificationKind.ORDER_PICKED_UP.channels()).containsExactly(Channel.PUSH);
        assertThat(NotificationKind.PAYMENT_REFUNDED.channels()).containsExactly(Channel.EMAIL);
    }
}
