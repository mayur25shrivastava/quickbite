package com.quickbite.ai.recommend;

import com.quickbite.common.events.MenuChanged;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** SQL of the recommendations: the dish catalog (from menu events) and what customers ordered (from order events). */
@Repository
public class RecommendationStore {

    private final JdbcTemplate jdbc;

    public RecommendationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Idempotent and order-safe: an event older than the stored state changes nothing, a replay writes the same values. */
    public void upsertMenu(MenuChanged m, Instant version) {
        jdbc.update("""
                INSERT INTO menu_catalog (item_id, restaurant_id, restaurant_name, cuisine, name, category, price, available, source_version_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (item_id) DO UPDATE SET restaurant_id = EXCLUDED.restaurant_id, restaurant_name = EXCLUDED.restaurant_name,
                    cuisine = EXCLUDED.cuisine, name = EXCLUDED.name, category = EXCLUDED.category, price = EXCLUDED.price,
                    available = EXCLUDED.available, source_version_at = EXCLUDED.source_version_at, updated_at = now()
                WHERE menu_catalog.source_version_at <= EXCLUDED.source_version_at""",
                m.itemId(), m.restaurantId(), m.restaurantName(), m.cuisine(), m.itemName(), m.category(), m.price(),
                m.available(), Timestamp.from(version));
    }

    /** One more order of this dish by this customer. NOT idempotent by itself: the caller de-duplicates by event id. */
    public void recordOrder(UUID customerId, UUID itemId, Instant orderedAt) {
        jdbc.update("""
                INSERT INTO order_history (customer_id, item_id, order_count, last_ordered_at) VALUES (?, ?, 1, ?)
                ON CONFLICT (customer_id, item_id) DO UPDATE
                    SET order_count = order_history.order_count + 1,
                        last_ordered_at = GREATEST(order_history.last_ordered_at, EXCLUDED.last_ordered_at)""",
                customerId, itemId, Timestamp.from(orderedAt));
    }

    /** The customer's most ordered dishes that are known in the catalog. */
    public List<HistoryItem> history(UUID customerId, int limit) {
        return jdbc.query("""
                SELECT h.item_id, c.name, c.cuisine, c.category, h.order_count
                  FROM order_history h JOIN menu_catalog c ON c.item_id = h.item_id
                 WHERE h.customer_id = ?
                 ORDER BY h.order_count DESC, h.last_ordered_at DESC LIMIT ?""",
                (rs, i) -> new HistoryItem(rs.getObject("item_id", UUID.class), rs.getString("name"), rs.getString("cuisine"),
                        rs.getString("category"), rs.getInt("order_count")),
                customerId, limit);
    }

    /** Dishes that can be ordered now, most popular first, with their popularity (orders by all customers). */
    public List<CatalogItem> availableItems(int limit) {
        return jdbc.query("""
                SELECT c.item_id, c.restaurant_id, c.restaurant_name, c.cuisine, c.name, c.category, c.price,
                       COALESCE(p.orders, 0) AS popularity
                  FROM menu_catalog c
                  LEFT JOIN (SELECT item_id, SUM(order_count) AS orders FROM order_history GROUP BY item_id) p ON p.item_id = c.item_id
                 WHERE c.available
                 ORDER BY popularity DESC, c.name LIMIT ?""",
                (rs, i) -> new CatalogItem(rs.getObject("item_id", UUID.class), rs.getObject("restaurant_id", UUID.class),
                        rs.getString("restaurant_name"), rs.getString("cuisine"), rs.getString("name"), rs.getString("category"),
                        rs.getBigDecimal("price"), rs.getLong("popularity")),
                limit);
    }
}
