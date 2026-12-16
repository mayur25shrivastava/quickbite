package com.quickbite.catalog.api;

import com.quickbite.catalog.api.dto.MenuItemRequest;
import com.quickbite.catalog.api.dto.MenuItemResponse;
import com.quickbite.catalog.api.dto.PageResponse;
import com.quickbite.catalog.api.dto.RestaurantRequest;
import com.quickbite.catalog.api.dto.RestaurantResponse;
import com.quickbite.catalog.api.dto.SetStockRequest;
import com.quickbite.catalog.api.dto.StockResponse;
import com.quickbite.catalog.application.CurrentUser;
import com.quickbite.catalog.application.MenuService;
import com.quickbite.catalog.application.RestaurantService;
import com.quickbite.catalog.infrastructure.cache.CachedValue;
import com.quickbite.common.security.AuthenticatedUser;
import com.quickbite.common.web.ApiException;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public API of the catalog. Reads are public; writes need a token (see SecurityConfig) and ownership
 * (see RestaurantAccess).
 */
@RestController
@RequestMapping("/api/catalog")
public class CatalogController {

    /** Response header telling the client whether the value came from the cache (HIT) or the database (MISS). */
    static final String CACHE_HEADER = "X-Cache";

    private static final int MAX_PAGE_SIZE = 50;

    private final RestaurantService restaurantService;
    private final MenuService menuService;

    public CatalogController(RestaurantService restaurantService, MenuService menuService) {
        this.restaurantService = restaurantService;
        this.menuService = menuService;
    }

    // ------------------------------------------------------------ restaurants

    @GetMapping("/restaurants")
    public PageResponse<RestaurantResponse> list(
            @RequestParam(required = false) String cuisine,
            @RequestParam(required = false, name = "q") String nameContains,
            @RequestParam(required = false) Boolean open,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "name") String sort) {
        if (page < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "page must be 0 or greater");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "size must be between 1 and " + MAX_PAGE_SIZE);
        }
        return restaurantService.search(cuisine, nameContains, open, PageRequest.of(page, size, toSort(sort)));
    }

    @GetMapping("/restaurants/{id}")
    public ResponseEntity<RestaurantResponse> getRestaurant(@PathVariable UUID id) {
        CachedValue<RestaurantResponse> result = restaurantService.getCached(id);
        if (result.value() == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Restaurant not found");
        }
        return ResponseEntity.ok().header(CACHE_HEADER, result.outcome().name()).body(result.value());
    }

    @PostMapping("/restaurants")
    @ResponseStatus(HttpStatus.CREATED)
    public RestaurantResponse createRestaurant(
            Authentication authentication, @Valid @RequestBody RestaurantRequest request) {
        return restaurantService.create(currentUser(authentication), request);
    }

    @PutMapping("/restaurants/{id}")
    public RestaurantResponse updateRestaurant(
            Authentication authentication, @PathVariable UUID id, @Valid @RequestBody RestaurantRequest request) {
        return restaurantService.update(currentUser(authentication), id, request);
    }

    // ------------------------------------------------------------ menu

    @GetMapping("/restaurants/{id}/menu")
    public ResponseEntity<List<MenuItemResponse>> getMenu(@PathVariable UUID id) {
        CachedValue<List<MenuItemResponse>> result = menuService.getMenuCached(id);
        if (result.value() == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Restaurant not found");
        }
        return ResponseEntity.ok().header(CACHE_HEADER, result.outcome().name()).body(result.value());
    }

    @PostMapping("/restaurants/{id}/menu-items")
    @ResponseStatus(HttpStatus.CREATED)
    public MenuItemResponse addMenuItem(
            Authentication authentication, @PathVariable UUID id, @Valid @RequestBody MenuItemRequest request) {
        return menuService.addItem(currentUser(authentication), id, request);
    }

    @PutMapping("/menu-items/{itemId}")
    public MenuItemResponse updateMenuItem(
            Authentication authentication, @PathVariable UUID itemId, @Valid @RequestBody MenuItemRequest request) {
        return menuService.updateItem(currentUser(authentication), itemId, request);
    }

    @PutMapping("/menu-items/{itemId}/stock")
    public StockResponse setStock(
            Authentication authentication, @PathVariable UUID itemId, @Valid @RequestBody SetStockRequest request) {
        return menuService.setStock(currentUser(authentication), itemId, request.quantity());
    }

    // ------------------------------------------------------------ helpers

    /** Only these sort names are accepted, so clients cannot sort by arbitrary (unindexed or private) columns. */
    private static Sort toSort(String sort) {
        Sort stableTieBreaker = Sort.by(Sort.Order.asc("id")); // keeps paging stable when values are equal
        return switch (sort) {
            case "name" -> Sort.by(Sort.Order.asc("name")).and(stableTieBreaker);
            case "rating" -> Sort.by(Sort.Order.desc("ratingAvg"), Sort.Order.asc("name")).and(stableTieBreaker);
            case "newest" -> Sort.by(Sort.Order.desc("createdAt")).and(stableTieBreaker);
            default -> throw new ApiException(HttpStatus.BAD_REQUEST, "sort must be one of: name, rating, newest");
        };
    }

    private static CurrentUser currentUser(Authentication authentication) {
        AuthenticatedUser principal = (AuthenticatedUser) authentication.getPrincipal();
        boolean admin = authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()));
        return new CurrentUser(principal.id(), admin);
    }
}
