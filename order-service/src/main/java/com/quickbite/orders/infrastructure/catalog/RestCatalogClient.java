package com.quickbite.orders.infrastructure.catalog;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Calls the catalog's public read API. Timeouts are set on the underlying HTTP client (see CatalogClientConfig).
 * Anything other than a clean answer ("here it is" or "404 not found") counts as "catalog unavailable".
 * Circuit breaker, retry and bulkhead are added around this class by ResilientCatalogClient (the @Primary bean).
 */
@Component
public class RestCatalogClient implements CatalogClient {

    private static final ParameterizedTypeReference<List<MenuItemInfo>> MENU_TYPE = new ParameterizedTypeReference<>() {
    };

    private final RestClient rest;

    public RestCatalogClient(RestClient catalogRestClient) {
        this.rest = catalogRestClient;
    }

    @Override
    public Optional<RestaurantInfo> findRestaurant(UUID restaurantId) {
        try {
            return Optional.ofNullable(rest.get()
                    .uri("/api/catalog/restaurants/{id}", restaurantId)
                    .retrieve()
                    .body(RestaurantInfo.class));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        } catch (RestClientException e) {
            throw new CatalogUnavailableException(e);
        }
    }

    @Override
    public Optional<List<MenuItemInfo>> findMenu(UUID restaurantId) {
        try {
            return Optional.ofNullable(rest.get()
                    .uri("/api/catalog/restaurants/{id}/menu", restaurantId)
                    .retrieve()
                    .body(MENU_TYPE));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        } catch (RestClientException e) {
            throw new CatalogUnavailableException(e);
        }
    }
}
