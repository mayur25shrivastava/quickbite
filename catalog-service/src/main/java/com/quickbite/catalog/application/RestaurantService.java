package com.quickbite.catalog.application;

import com.fasterxml.jackson.core.type.TypeReference;
import com.quickbite.catalog.api.dto.PageResponse;
import com.quickbite.catalog.api.dto.RestaurantRequest;
import com.quickbite.catalog.api.dto.RestaurantResponse;
import com.quickbite.catalog.config.CacheProperties;
import com.quickbite.catalog.domain.Restaurant;
import com.quickbite.catalog.domain.RestaurantRepository;
import com.quickbite.catalog.domain.RestaurantSpecifications;
import com.quickbite.catalog.infrastructure.cache.CacheInvalidator;
import com.quickbite.catalog.infrastructure.cache.CacheKeys;
import com.quickbite.catalog.infrastructure.cache.CacheService;
import com.quickbite.catalog.infrastructure.cache.CachedValue;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RestaurantService {

    private static final Logger log = LoggerFactory.getLogger(RestaurantService.class);
    private static final TypeReference<RestaurantResponse> RESTAURANT_TYPE = new TypeReference<>() {
    };

    private final RestaurantRepository restaurants;
    private final RestaurantAccess access;
    private final CacheService cache;
    private final CacheInvalidator invalidator;
    private final CacheProperties cacheProperties;

    public RestaurantService(
            RestaurantRepository restaurants,
            RestaurantAccess access,
            CacheService cache,
            CacheInvalidator invalidator,
            CacheProperties cacheProperties) {
        this.restaurants = restaurants;
        this.access = access;
        this.cache = cache;
        this.invalidator = invalidator;
        this.cacheProperties = cacheProperties;
    }

    @Transactional
    public RestaurantResponse create(CurrentUser user, RestaurantRequest request) {
        Restaurant restaurant = new Restaurant(
                user.id(),
                request.name().trim(),
                blankToNull(request.cuisine()),
                request.address().trim(),
                request.latitude(),
                request.longitude(),
                request.open() == null || request.open());
        Restaurant saved = restaurants.save(restaurant);
        log.info("Restaurant created id={} owner={}", saved.getId(), user.id());
        return RestaurantResponse.from(saved);
    }

    @Transactional
    public RestaurantResponse update(CurrentUser user, UUID restaurantId, RestaurantRequest request) {
        Restaurant restaurant = access.requireManageable(user, restaurantId);
        restaurant.update(
                request.name().trim(),
                blankToNull(request.cuisine()),
                request.address().trim(),
                request.latitude(),
                request.longitude(),
                request.open() == null || request.open());
        // Flush now so a concurrent-edit conflict surfaces here, and so updatedAt is set before we build the response.
        Restaurant saved = restaurants.saveAndFlush(restaurant);
        invalidator.evictAfterCommit(CacheKeys.restaurant(restaurantId));
        log.info("Restaurant updated id={} by={}", restaurantId, user.id());
        return RestaurantResponse.from(saved);
    }

    /** Cached read. The value is null when the restaurant does not exist (that fact is cached too). */
    public CachedValue<RestaurantResponse> getCached(UUID restaurantId) {
        return cache.get(
                CacheKeys.restaurant(restaurantId),
                RESTAURANT_TYPE,
                cacheProperties.restaurantTtl(),
                () -> restaurants.findById(restaurantId).map(RestaurantResponse::from).orElse(null));
    }

    /** Filtered, paged list. Not cached: the number of filter/page combinations is unbounded and hit rates would be poor. */
    public PageResponse<RestaurantResponse> search(String cuisine, String nameContains, Boolean open, Pageable pageable) {
        return PageResponse.from(
                restaurants.findAll(RestaurantSpecifications.filter(cuisine, nameContains, open), pageable)
                        .map(RestaurantResponse::from));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
