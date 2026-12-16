package com.quickbite.orders.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * A tiny stand-in for the catalog-service's public read API (a JDK HttpServer, no extra library). Tests register
 * restaurants and menus, and can make it fail or respond slowly to exercise the order-service's error handling.
 */
public final class FakeCatalogServer {

    public enum Mode { NORMAL, DOWN, SLOW }

    public record Item(UUID id, String name, BigDecimal price, boolean available) {
        public static Item of(String name, String price) {
            return new Item(UUID.randomUUID(), name, new BigDecimal(price), true);
        }

        public Item unavailable() {
            return new Item(id, name, price, false);
        }
    }

    private record Restaurant(String name, boolean open, List<Item> menu) {
    }

    private static final String UUID_REGEX = "[0-9a-fA-F-]{36}";
    private static final Pattern RESTAURANT_PATH = Pattern.compile("/api/catalog/restaurants/(" + UUID_REGEX + ")");
    private static final Pattern MENU_PATH = Pattern.compile("/api/catalog/restaurants/(" + UUID_REGEX + ")/menu");

    private final HttpServer server;
    private final Map<UUID, Restaurant> restaurants = new ConcurrentHashMap<>();
    private volatile Mode mode = Mode.NORMAL;

    private FakeCatalogServer(HttpServer server) {
        this.server = server;
    }

    public static FakeCatalogServer start() {
        try {
            HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            FakeCatalogServer fake = new FakeCatalogServer(http);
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

    public UUID addRestaurant(String name, boolean open, Item... items) {
        UUID id = UUID.randomUUID();
        restaurants.put(id, new Restaurant(name, open, List.of(items)));
        return id;
    }

    public void setMode(Mode mode) {
        this.mode = mode;
    }

    public void stop() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        try {
            if (mode == Mode.DOWN) {
                respond(exchange, 503, "{\"title\":\"down\"}");
                return;
            }
            if (mode == Mode.SLOW) {
                Thread.sleep(3000);
            }
            String path = exchange.getRequestURI().getPath();
            Matcher menu = MENU_PATH.matcher(path);
            Matcher restaurant = RESTAURANT_PATH.matcher(path);
            if (menu.matches()) {
                Restaurant found = restaurants.get(UUID.fromString(menu.group(1)));
                if (found == null) {
                    respond(exchange, 404, "{\"title\":\"Not Found\"}");
                } else {
                    respond(exchange, 200, menuJson(found));
                }
            } else if (restaurant.matches()) {
                UUID id = UUID.fromString(restaurant.group(1));
                Restaurant found = restaurants.get(id);
                if (found == null) {
                    respond(exchange, 404, "{\"title\":\"Not Found\"}");
                } else {
                    respond(exchange, 200,
                            "{\"id\":\"" + id + "\",\"name\":\"" + found.name() + "\",\"open\":" + found.open() + "}");
                }
            } else {
                respond(exchange, 404, "{\"title\":\"Not Found\"}");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String menuJson(Restaurant restaurant) {
        return restaurant.menu().stream()
                .map(i -> "{\"id\":\"" + i.id() + "\",\"name\":\"" + i.name() + "\",\"price\":" + i.price().toPlainString()
                        + ",\"available\":" + i.available() + "}")
                .collect(Collectors.joining(",", "[", "]"));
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
