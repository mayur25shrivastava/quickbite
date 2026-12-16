package com.quickbite.notification.handling;

import com.quickbite.notification.store.Recipient;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import org.springframework.stereotype.Component;

/** The wording of every message. Plain Java on purpose: easy to read and to test, no template engine needed yet. */
@Component
public class NotificationTemplates {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    public record Content(String title, String body) {
    }

    /** Extra facts some messages need; the rest are null. */
    public record Details(String reason, Instant eta, String courierName, BigDecimal amount) {

        public static Details none() {
            return new Details(null, null, null, null);
        }

        public static Details reason(String reason) {
            return new Details(reason, null, null, null);
        }

        public static Details eta(Instant eta) {
            return new Details(null, eta, null, null);
        }

        public static Details courier(String name, Instant eta) {
            return new Details(null, eta, name, null);
        }

        public static Details amount(BigDecimal amount) {
            return new Details(null, null, null, amount);
        }
    }

    public Content render(NotificationKind kind, Recipient order, Details d) {
        String restaurant = order.restaurantName();
        String ref = "#" + order.orderId().toString().substring(0, 8);
        return switch (kind) {
            case ORDER_PLACED -> new Content("Order placed",
                    "We received your order " + ref + " from " + restaurant + " (" + money(order.totalAmount(), order.currency())
                            + "). We are checking stock and payment.");
            case ORDER_CONFIRMED -> new Content("Order confirmed",
                    "Your order " + ref + " from " + restaurant + " is confirmed."
                            + (d.eta() == null ? "" : " Estimated delivery: " + TIME.format(d.eta()) + "."));
            case ORDER_REJECTED -> new Content("Order could not be placed",
                    "Sorry, your order " + ref + " from " + restaurant + " could not be placed" + because(d.reason()) + ".");
            case ORDER_CANCELLED -> new Content("Order cancelled",
                    "Your order " + ref + " from " + restaurant + " was cancelled" + because(d.reason()) + ".");
            case PAYMENT_RECEIVED -> new Content("Payment received",
                    "We received your payment of " + money(d.amount(), order.currency()) + " for order " + ref + ".");
            case PAYMENT_FAILED -> new Content("Payment failed",
                    "We could not charge your payment for order " + ref + because(d.reason()) + ". Nothing was taken.");
            case PAYMENT_REFUNDED -> new Content("Refund issued",
                    "Your payment of " + money(d.amount(), order.currency()) + " for order " + ref + " was refunded.");
            case COURIER_ASSIGNED -> new Content("Courier assigned",
                    (d.courierName() == null ? "A courier" : d.courierName()) + " will deliver your order " + ref + "."
                            + (d.eta() == null ? "" : " Estimated arrival: " + TIME.format(d.eta()) + "."));
            case ORDER_PICKED_UP -> new Content("On the way",
                    "Your order " + ref + " was picked up from " + restaurant + " and is on its way.");
            case ORDER_DELIVERED -> new Content("Delivered",
                    "Your order " + ref + " was delivered. Enjoy your meal!");
        };
    }

    private static String because(String reason) {
        return reason == null || reason.isBlank() ? "" : ": " + reason;
    }

    private static String money(BigDecimal amount, String currency) {
        return (amount == null ? "?" : amount.toPlainString()) + " " + currency;
    }
}
