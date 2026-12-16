package com.quickbite.catalog.application;

import com.fasterxml.jackson.core.type.TypeReference;
import com.quickbite.catalog.api.dto.MenuItemRequest;
import com.quickbite.catalog.api.dto.MenuItemResponse;
import com.quickbite.catalog.api.dto.StockResponse;
import com.quickbite.catalog.config.CacheProperties;
import com.quickbite.catalog.domain.Inventory;
import com.quickbite.catalog.domain.InventoryRepository;
import com.quickbite.catalog.domain.MenuItem;
import com.quickbite.catalog.domain.MenuItemRepository;
import com.quickbite.catalog.domain.Restaurant;
import com.quickbite.catalog.domain.RestaurantRepository;
import com.quickbite.catalog.infrastructure.cache.CacheInvalidator;
import com.quickbite.catalog.infrastructure.cache.CacheKeys;
import com.quickbite.catalog.infrastructure.cache.CacheService;
import com.quickbite.catalog.infrastructure.cache.CachedValue;
import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.MenuChanged;
import com.quickbite.common.events.Topics;
import com.quickbite.common.messaging.OutboxWriter;
import com.quickbite.common.web.ApiException;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MenuService {

    private static final Logger log = LoggerFactory.getLogger(MenuService.class);
    private static final TypeReference<List<MenuItemResponse>> MENU_TYPE = new TypeReference<>() {
    };

    private final RestaurantRepository restaurants;
    private final MenuItemRepository menuItems;
    private final InventoryRepository inventories;
    private final RestaurantAccess access;
    private final InventoryService inventoryService;
    private final CacheService cache;
    private final CacheInvalidator invalidator;
    private final CacheProperties cacheProperties;
    private final OutboxWriter outbox;

    public MenuService(
            RestaurantRepository restaurants,
            MenuItemRepository menuItems,
            InventoryRepository inventories,
            RestaurantAccess access,
            InventoryService inventoryService,
            CacheService cache,
            CacheInvalidator invalidator,
            CacheProperties cacheProperties,
            OutboxWriter outbox) {
        this.restaurants = restaurants;
        this.menuItems = menuItems;
        this.inventories = inventories;
        this.access = access;
        this.inventoryService = inventoryService;
        this.cache = cache;
        this.invalidator = invalidator;
        this.cacheProperties = cacheProperties;
        this.outbox = outbox;
    }

    /** Creates the item and its stock row in one transaction. */
    @Transactional
    public MenuItemResponse addItem(CurrentUser user, UUID restaurantId, MenuItemRequest request) {
        Restaurant restaurant = access.requireManageable(user, restaurantId);

        MenuItem item = menuItems.save(new MenuItem(
                restaurantId,
                request.name().trim(),
                blankToNull(request.description()),
                request.price(),
                blankToNull(request.category()),
                request.available() == null || request.available()));
        inventories.save(new Inventory(item.getId(), request.initialStock() == null ? 0 : request.initialStock()));
        publishMenuChanged(restaurant, item);

        invalidator.evictAfterCommit(CacheKeys.menu(restaurantId));
        log.info("Menu item created id={} restaurant={} by={}", item.getId(), restaurantId, user.id());
        return MenuItemResponse.from(item);
    }

    @Transactional
    public MenuItemResponse updateItem(CurrentUser user, UUID itemId, MenuItemRequest request) {
        MenuItem item = findItem(itemId);
        Restaurant restaurant = access.requireManageable(user, item.getRestaurantId());

        item.update(
                request.name().trim(),
                blankToNull(request.description()),
                request.price(),
                blankToNull(request.category()),
                request.available() == null || request.available());
        MenuItem saved = menuItems.saveAndFlush(item);
        publishMenuChanged(restaurant, saved);

        invalidator.evictAfterCommit(CacheKeys.menu(item.getRestaurantId()));
        log.info("Menu item updated id={} by={}", itemId, user.id());
        return MenuItemResponse.from(saved);
    }

    /**
     * Sets the available stock of an item. Deliberately NOT @Transactional: the stock change takes a lock and runs its
     * own short transaction inside it (see InventoryService); an outer transaction would hold a database connection
     * while waiting for the lock and would end after the lock is released.
     */
    public StockResponse setStock(CurrentUser user, UUID itemId, int quantity) {
        MenuItem item = findItem(itemId);
        access.requireManageable(user, item.getRestaurantId());
        return inventoryService.setStock(itemId, quantity);
    }

    /** Cached read. The value is null when the restaurant does not exist. An existing restaurant with no items gives an empty list. */
    public CachedValue<List<MenuItemResponse>> getMenuCached(UUID restaurantId) {
        return cache.get(
                CacheKeys.menu(restaurantId),
                MENU_TYPE,
                cacheProperties.menuTtl(),
                () -> loadMenu(restaurantId));
    }

    private List<MenuItemResponse> loadMenu(UUID restaurantId) {
        if (!restaurants.existsById(restaurantId)) {
            return null;
        }
        return menuItems.findByRestaurantIdOrderByCategoryAscNameAsc(restaurantId).stream()
                .map(MenuItemResponse::from)
                .toList();
    }

    /** Same transaction as the change (outbox), so the AI index and the search index can never miss a menu change. */
    private void publishMenuChanged(Restaurant restaurant, MenuItem item) {
        MenuChanged payload = new MenuChanged(
                restaurant.getId(), restaurant.getName(), restaurant.getCuisine(),
                item.getId(), item.getName(), item.getDescription(), item.getPrice(), item.getCategory(), item.isAvailable());
        outbox.append(Topics.MENU_CHANGED, EventEnvelope.of(
                EventTypes.MENU_CHANGED, item.getId().toString(), "catalog-service", MDC.get("correlationId"), null, payload));
    }

    private MenuItem findItem(UUID itemId) {
        return menuItems.findById(itemId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Menu item not found"));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
