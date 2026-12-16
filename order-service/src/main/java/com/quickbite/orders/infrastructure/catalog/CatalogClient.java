package com.quickbite.orders.infrastructure.catalog;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** What the order-service needs to ask the catalog-service. An interface so tests can use a fake. */
public interface CatalogClient {

    /** Empty if the restaurant does not exist. @throws CatalogUnavailableException if the catalog cannot answer. */
    Optional<RestaurantInfo> findRestaurant(UUID restaurantId);

    /** Empty if the restaurant does not exist. @throws CatalogUnavailableException if the catalog cannot answer. */
    Optional<List<MenuItemInfo>> findMenu(UUID restaurantId);
}
