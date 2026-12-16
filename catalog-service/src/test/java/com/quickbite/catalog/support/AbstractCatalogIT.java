package com.quickbite.catalog.support;

import com.quickbite.catalog.domain.Inventory;
import com.quickbite.catalog.domain.InventoryRepository;
import com.quickbite.catalog.domain.MenuItem;
import com.quickbite.catalog.domain.MenuItemRepository;
import com.quickbite.catalog.domain.Restaurant;
import com.quickbite.catalog.domain.RestaurantRepository;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;

/**
 * Base class for integration tests that need the whole service with a real PostgreSQL, Redis and Kafka
 * (Testcontainers; needs Docker). The three containers start once per test JVM and are shared by all subclasses; Ryuk
 * (Testcontainers' cleanup container) removes them at the end. Tests therefore must not depend on an empty database:
 * each test creates its own data with fresh random ids.
 *
 * <p>Runs under {@code mvn verify} (failsafe picks up *IT classes).
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "app.jwt.secret=" + TestTokens.SECRET,
            "app.jwt.issuer=" + TestTokens.ISSUER,
            "app.internal.api-key=" + AbstractCatalogIT.INTERNAL_KEY,
            // 100 test threads queue on one item lock; they must not give up while waiting their turn.
            "app.inventory.lock-wait=PT30S"
        })
public abstract class AbstractCatalogIT {

    public static final String INTERNAL_KEY = "it-internal-key-it-internal-key";

    protected static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");
protected static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

protected static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.8.1");

    static {
        POSTGRES.start();
        REDIS.start();
        KAFKA.start();
    }

    @DynamicPropertySource
    static void containerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @LocalServerPort
    protected int port;

    @Autowired
    protected RestaurantRepository restaurantRepository;

    @Autowired
    protected MenuItemRepository menuItemRepository;

    @Autowired
    protected InventoryRepository inventoryRepository;

    /** Creates a restaurant directly in the database (fast; bypasses the API). */
    protected UUID newRestaurant(UUID ownerId) {
        return restaurantRepository
                .save(new Restaurant(ownerId, "Test Restaurant", "test", "1 Test Street", null, null, true))
                .getId();
    }

    /** Creates a menu item with the given stock directly in the database. Returns the item id. */
    protected UUID newItem(int stock) {
        UUID restaurantId = newRestaurant(UUID.randomUUID());
        return newItemIn(restaurantId, stock);
    }

    protected UUID newItemIn(UUID restaurantId, int stock) {
        UUID itemId = menuItemRepository
                .save(new MenuItem(restaurantId, "Test Item", null, new BigDecimal("9.50"), "main", true))
                .getId();
        inventoryRepository.save(new Inventory(itemId, stock));
        return itemId;
    }

    protected Inventory inventoryOf(UUID itemId) {
        return inventoryRepository.findById(itemId).orElseThrow();
    }
}
