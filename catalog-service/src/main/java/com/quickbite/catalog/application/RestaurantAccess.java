package com.quickbite.catalog.application;

import com.quickbite.catalog.domain.Restaurant;
import com.quickbite.catalog.domain.RestaurantRepository;
import com.quickbite.common.web.ApiException;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * The ownership rule, in one place: a restaurant can be changed by its owner or by an ADMIN.
 *
 * <p>The security config only checks that the caller is logged in (and for creating, that they have the right role).
 * "Is this restaurant yours?" depends on data, so it is checked here.
 */
@Component
public class RestaurantAccess {

    private final RestaurantRepository restaurants;

    public RestaurantAccess(RestaurantRepository restaurants) {
        this.restaurants = restaurants;
    }

    /**
     * @throws ApiException 404 if the restaurant does not exist, 403 if the caller may not change it
     */
    public Restaurant requireManageable(CurrentUser user, UUID restaurantId) {
        Restaurant restaurant = restaurants.findById(restaurantId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Restaurant not found"));
        if (!user.admin() && !restaurant.getOwnerId().equals(user.id())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "You do not manage this restaurant");
        }
        return restaurant;
    }
}
