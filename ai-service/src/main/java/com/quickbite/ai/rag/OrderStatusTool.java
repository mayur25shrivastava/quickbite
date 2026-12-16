package com.quickbite.ai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The chatbot's one "tool": looking up the caller's order. It is deliberately NOT chosen by the language model. A plain rule
 * decides when an order question is asked and which order id is used (an id written by the customer, or their latest order),
 * and the result goes into the prompt as DATA. So a prompt injection cannot make the tool run, cannot change which order
 * is read, and the order-service refuses orders that are not the caller's. (With real function calling the model would
 * choose the arguments; that is more flexible and needs these same two protections.)
 */
public class OrderStatusTool {

    private static final Pattern UUID_PATTERN =
            Pattern.compile("\\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\b");
    // Only STATUS questions count. "Can I cancel my order?" is a policy question and must not trigger a lookup.
    private static final Pattern LATEST_ORDER = Pattern.compile(
            "(?i)\\b(where('?s| is) my (order|food|delivery)"
                    + "|(my |the )?(last|latest|recent|current) (order|delivery)"
                    + "|order status|status of (my|the|this) order"
                    + "|track(ing)? (my |the )?(order|delivery)"
                    + "|has my (order|food|delivery) (arrived|come)"
                    + "|when (will|does) my (order|food|delivery) (arrive|come))\\b");

    /** What the question is asking for. */
    public sealed interface Intent permits NoOrder, SpecificOrder, LatestOrder {
    }

    public record NoOrder() implements Intent {
    }

    public record SpecificOrder(UUID orderId) implements Intent {
    }

    public record LatestOrder() implements Intent {
    }

    /** What the lookup found. {@code factText} is null when there is nothing to tell the model. */
    public record Result(Outcome outcome, UUID orderId, String factText) {
    }

    public enum Outcome { FOUND, NOT_FOUND, NO_ORDERS, UNAVAILABLE }

    private final OrderClient client;

    public OrderStatusTool(OrderClient client) {
        this.client = client;
    }

    public static Intent detect(String message) {
        Matcher id = UUID_PATTERN.matcher(message);
        if (id.find()) {
            return new SpecificOrder(UUID.fromString(id.group()));
        }
        return LATEST_ORDER.matcher(message).find() ? new LatestOrder() : new NoOrder();
    }

    public Result lookup(Intent intent, String authorizationHeader) {
        try {
            if (intent instanceof SpecificOrder specific) {
                Optional<JsonNode> order = client.getOrder(authorizationHeader, specific.orderId());
                return order.map(o -> found(o, specific.orderId()))
                        .orElseGet(() -> new Result(Outcome.NOT_FOUND, specific.orderId(), null));
            }
            if (intent instanceof LatestOrder) {
                Optional<JsonNode> order = client.latestOrder(authorizationHeader);
                return order.map(o -> found(o, uuid(o.path("orderId").asText(null))))
                        .orElseGet(() -> new Result(Outcome.NO_ORDERS, null, null));
            }
            throw new IllegalArgumentException("Nothing to look up");
        } catch (OrderLookupException e) {
            return new Result(Outcome.UNAVAILABLE, null, null);
        }
    }

    private static Result found(JsonNode order, UUID id) {
        return new Result(Outcome.FOUND, id, describe(order));
    }

    /** One line of facts. Only fields the customer may see; text from the data is flattened and cut so it cannot grow a prompt. */
    static String describe(JsonNode order) {
        StringBuilder sb = new StringBuilder("Your order");
        String restaurant = order.path("restaurantName").asText("");
        if (!restaurant.isBlank()) {
            sb.append(" from ").append(restaurant);
        }
        sb.append(" has status ").append(order.path("status").asText("UNKNOWN")).append('.');
        List<String> items = new ArrayList<>();
        for (JsonNode item : order.path("items")) {
            items.add(item.path("qty").asInt(1) + " x " + item.path("name").asText("item"));
        }
        if (!items.isEmpty()) {
            sb.append(" Items: ").append(String.join(", ", items)).append('.');
        }
        if (!order.path("totalAmount").isMissingNode() && !order.path("totalAmount").isNull()) {
            JsonNode total = order.path("totalAmount");
            String amount = total.isNumber() ? total.decimalValue().setScale(2, java.math.RoundingMode.HALF_UP).toPlainString() : total.asText();
            sb.append(" Total: ").append(amount).append(' ')
                    .append(order.path("currency").asText("")).append('.');
        }
        if (!order.path("eta").isMissingNode() && !order.path("eta").isNull()) {
            sb.append(" Estimated delivery: ").append(order.path("eta").asText()).append('.');
        }
        JsonNode timeline = order.path("timeline");
        if (timeline.isArray() && !timeline.isEmpty()) {
            JsonNode last = timeline.get(timeline.size() - 1);
            sb.append(" Last update: ").append(last.path("status").asText()).append(" at ").append(last.path("at").asText());
            String reason = last.path("reason").asText("");
            if (!reason.isBlank()) {
                sb.append(" (").append(reason).append(')');
            }
            sb.append('.');
        }
        String text = sb.toString().replaceAll("\\s+", " ");
        return text.length() > 600 ? text.substring(0, 600) : text;
    }

    private static UUID uuid(String value) {
        try {
            return value == null ? null : UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
