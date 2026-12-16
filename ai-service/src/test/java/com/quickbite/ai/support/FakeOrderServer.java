package com.quickbite.ai.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A stand-in for the order-service read API. Like the real one it answers 404 for an order that does not belong to the
 * caller; it recognises the caller by the exact Authorization header the order was registered with, and it remembers every
 * header it saw, so tests can prove the customer's own token was forwarded.
 */
public final class FakeOrderServer {

    private record Order(String ownerAuthorization, String status, String restaurant, UUID restaurantId) {
    }

    private static final Pattern ORDER_PATH = Pattern.compile("/api/orders/([0-9a-fA-F-]{36})");

    private final HttpServer server;
    private final Map<UUID, Order> orders = new ConcurrentHashMap<>();
    private final List<String> seenAuthorizations = new CopyOnWriteArrayList<>();
    private volatile boolean down;

    private FakeOrderServer(HttpServer server) {
        this.server = server;
    }

    public static FakeOrderServer start() {
        try {
            HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            FakeOrderServer fake = new FakeOrderServer(http);
            http.createContext("/", fake::handle);
            http.start();
            return fake;
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** Registers an order that only the holder of {@code ownerToken} may read. */
    public UUID addOrder(String ownerToken, String status, String restaurant) {
        return addOrder(ownerToken, status, restaurant, UUID.randomUUID());
    }

    /** Same, for a known restaurant id (review tests group orders by restaurant). */
    public UUID addOrder(String ownerToken, String status, String restaurant, UUID restaurantId) {
        UUID id = UUID.randomUUID();
        orders.put(id, new Order("Bearer " + ownerToken, status, restaurant, restaurantId));
        return id;
    }

    public List<String> seenAuthorizations() {
        return seenAuthorizations;
    }

    public void setDown(boolean down) {
        this.down = down;
    }

    public void stop() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String authorization = exchange.getRequestHeaders().getFirst("Authorization");
        seenAuthorizations.add(String.valueOf(authorization));
        if (down) {
            respond(exchange, 503, "{\"title\":\"down\"}");
            return;
        }
        String path = exchange.getRequestURI().getPath();
        Matcher one = ORDER_PATH.matcher(path);
        if (one.matches()) {
            Order order = orders.get(UUID.fromString(one.group(1)));
            if (order == null || !order.ownerAuthorization().equals(authorization)) {
                respond(exchange, 404, "{\"title\":\"Order not found\"}");
            } else {
                respond(exchange, 200, json(UUID.fromString(one.group(1)), order));
            }
        } else if (path.equals("/api/orders")) {
            String own = orders.entrySet().stream()
                    .filter(e -> e.getValue().ownerAuthorization().equals(authorization))
                    .map(e -> json(e.getKey(), e.getValue()))
                    .findFirst().orElse(null);
            String content = own == null ? "[]" : "[" + own + "]";
            respond(exchange, 200, "{\"content\":" + content + ",\"page\":0,\"size\":1,\"totalElements\":"
                    + (own == null ? 0 : 1) + ",\"totalPages\":" + (own == null ? 0 : 1) + "}");
        } else {
            respond(exchange, 404, "{\"title\":\"Not Found\"}");
        }
    }

    private static String json(UUID id, Order order) {
        return "{\"orderId\":\"" + id + "\",\"status\":\"" + order.status() + "\",\"restaurantId\":\"" + order.restaurantId()
                + "\",\"restaurantName\":\"" + order.restaurant()
                + "\",\"items\":[{\"itemId\":\"" + UUID.randomUUID() + "\",\"name\":\"Margherita\",\"qty\":2,\"unitPrice\":249.00}]"
                + ",\"totalAmount\":498.00,\"currency\":\"INR\",\"deliveryAddress\":\"12 Lake Road\","
                + "\"timeline\":[{\"status\":\"PENDING\",\"at\":\"2026-01-01T10:00:00Z\",\"reason\":null},"
                + "{\"status\":\"" + order.status() + "\",\"at\":\"2026-01-01T10:01:00Z\",\"reason\":null}],"
                + "\"eta\":\"2026-01-01T10:40:00Z\",\"createdAt\":\"2026-01-01T10:00:00Z\",\"updatedAt\":\"2026-01-01T10:01:00Z\"}";
    }

    private static void respond(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
