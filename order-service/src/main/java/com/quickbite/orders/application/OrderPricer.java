package com.quickbite.orders.application;

import com.quickbite.common.web.ApiException;
import com.quickbite.orders.api.dto.PlaceOrderRequest;
import com.quickbite.orders.domain.OrderItem;
import com.quickbite.orders.infrastructure.catalog.MenuItemInfo;
import com.quickbite.orders.infrastructure.catalog.RestaurantInfo;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;

/**
 * Turns a request plus the catalog's answer into priced order lines: the price snapshot. Pure logic, no I/O.
 * The client never supplies prices; they come from the catalog.
 */
public final class OrderPricer {

    /** Upper bound of one item's quantity after duplicate lines are added up. */
    static final int MAX_QTY_PER_ITEM = 50;

    private OrderPricer() {
    }

    public static List<OrderItem> price(PlaceOrderRequest request, RestaurantInfo restaurant, List<MenuItemInfo> menu) {
        if (!restaurant.open()) {
            throw new ApiException(HttpStatus.CONFLICT, "Restaurant is currently closed");
        }

        Map<UUID, MenuItemInfo> menuById = menu.stream()
                .collect(Collectors.toMap(MenuItemInfo::id, Function.identity(), (first, second) -> first));

        // Add up duplicate lines; a TreeMap makes the result order (and error messages) deterministic.
        TreeMap<UUID, Integer> wanted = new TreeMap<>();
        for (PlaceOrderRequest.Line line : request.items()) {
            wanted.merge(line.itemId(), line.qty(), Integer::sum);
        }

        List<UUID> unknown = new ArrayList<>();
        List<UUID> unavailable = new ArrayList<>();
        List<OrderItem> lines = new ArrayList<>();
        for (Map.Entry<UUID, Integer> entry : wanted.entrySet()) {
            MenuItemInfo item = menuById.get(entry.getKey());
            if (item == null) {
                unknown.add(entry.getKey());
            } else if (!item.available()) {
                unavailable.add(entry.getKey());
            } else if (entry.getValue() > MAX_QTY_PER_ITEM) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "At most " + MAX_QTY_PER_ITEM + " of one item per order: " + item.name());
            } else {
                lines.add(new OrderItem(item.id(), item.name(), entry.getValue(), item.price()));
            }
        }
        if (!unknown.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Items not on this restaurant's menu: " + unknown);
        }
        if (!unavailable.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "Items currently unavailable: " + unavailable);
        }
        return lines;
    }
}
