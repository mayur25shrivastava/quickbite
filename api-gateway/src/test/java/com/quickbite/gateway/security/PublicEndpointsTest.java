package com.quickbite.gateway.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class PublicEndpointsTest {

    @Test
    void registerLoginAndRefreshArePublic() {
        assertThat(PublicEndpoints.isPublic(HttpMethod.POST, "/api/auth/register")).isTrue();
        assertThat(PublicEndpoints.isPublic(HttpMethod.POST, "/api/auth/login")).isTrue();
        assertThat(PublicEndpoints.isPublic(HttpMethod.POST, "/api/auth/refresh")).isTrue();
    }

    @Test
    void otherAuthEndpointsAreProtected() {
        assertThat(PublicEndpoints.isPublic(HttpMethod.GET, "/api/auth/me")).isFalse();
        assertThat(PublicEndpoints.isPublic(HttpMethod.GET, "/api/auth/admin/ping")).isFalse();
    }

    @Test
    void methodMustMatch() {
        assertThat(PublicEndpoints.isPublic(HttpMethod.GET, "/api/auth/login")).isFalse();
        assertThat(PublicEndpoints.isPublic(HttpMethod.PUT, "/api/auth/register")).isFalse();
    }

    @Test
    void unexpectedPathVariantsFailClosed() {
        assertThat(PublicEndpoints.isPublic(HttpMethod.POST, "/api/auth/login/")).isFalse();
        assertThat(PublicEndpoints.isPublic(HttpMethod.POST, "/api/auth/login/../admin/ping")).isFalse();
        assertThat(PublicEndpoints.isPublic(HttpMethod.POST, "/api/auth//login")).isFalse();
        assertThat(PublicEndpoints.isPublic(HttpMethod.POST, "/API/AUTH/LOGIN")).isFalse();
    }

    @Test
    void anythingElseIsProtected() {
        assertThat(PublicEndpoints.isPublic(HttpMethod.GET, "/api/restaurants")).isFalse();
        assertThat(PublicEndpoints.isPublic(HttpMethod.POST, "/api/orders")).isFalse();
    }

    private static final String ID = "123e4567-e89b-12d3-a456-426614174000";

    @Test
    void catalogReadsArePublic() {
        assertThat(PublicEndpoints.isPublic(HttpMethod.GET, "/api/catalog/restaurants")).isTrue();
        assertThat(PublicEndpoints.isPublic(HttpMethod.GET, "/api/catalog/restaurants/" + ID)).isTrue();
        assertThat(PublicEndpoints.isPublic(HttpMethod.GET, "/api/catalog/restaurants/" + ID + "/menu")).isTrue();
    }

    @Test
    void catalogWritesAreProtected() {
        assertThat(PublicEndpoints.isPublic(HttpMethod.POST, "/api/catalog/restaurants")).isFalse();
        assertThat(PublicEndpoints.isPublic(HttpMethod.PUT, "/api/catalog/restaurants/" + ID)).isFalse();
        assertThat(PublicEndpoints.isPublic(HttpMethod.POST, "/api/catalog/restaurants/" + ID + "/menu-items")).isFalse();
        assertThat(PublicEndpoints.isPublic(HttpMethod.PUT, "/api/catalog/menu-items/" + ID + "/stock")).isFalse();
    }

    @Test
    void catalogPathVariantsFailClosed() {
        assertThat(PublicEndpoints.isPublic(HttpMethod.GET, "/api/catalog/restaurants/")).isFalse();
        assertThat(PublicEndpoints.isPublic(HttpMethod.GET, "/api/catalog/restaurants/" + ID + "/")).isFalse();
        assertThat(PublicEndpoints.isPublic(HttpMethod.GET, "/api/catalog/restaurants/not-a-uuid")).isFalse();
        assertThat(PublicEndpoints.isPublic(HttpMethod.GET, "/api/catalog/restaurants/" + ID + "/menu-items")).isFalse();
        assertThat(PublicEndpoints.isPublic(HttpMethod.GET, "/api/catalog/restaurants/" + ID + "/../x")).isFalse();
        assertThat(PublicEndpoints.isPublic(HttpMethod.GET, "/api/catalog/menu-items/" + ID)).isFalse();
        assertThat(PublicEndpoints.isPublic(HttpMethod.GET, "/internal/inventory/items/" + ID)).isFalse();
    }

    @Test
    void optionsPreflightIsAlwaysPublic() {
        assertThat(PublicEndpoints.isPublic(HttpMethod.OPTIONS, "/api/orders")).isTrue();
    }

    @Test
    void nullsAreProtected() {
        assertThat(PublicEndpoints.isPublic(null, "/api/auth/login")).isFalse();
        assertThat(PublicEndpoints.isPublic(HttpMethod.POST, null)).isFalse();
    }
        @Test
    void dishSearchIsPublicButOnlyForGetOnTheExactPath() {
        assertThat(PublicEndpoints.isPublic(HttpMethod.GET, "/api/search")).isTrue();
        assertThat(PublicEndpoints.isPublic(HttpMethod.POST, "/api/search")).isFalse();
        assertThat(PublicEndpoints.isPublic(HttpMethod.GET, "/api/search/")).isFalse();
        assertThat(PublicEndpoints.isPublic(HttpMethod.GET, "/api/search/admin")).isFalse();
    }
        @Test
    void reviewSummaryIsPublicOnlyForGetOnTheExactPath() {
        assertThat(PublicEndpoints.isPublic(HttpMethod.GET, "/api/ai/restaurants/" + ID + "/review-summary")).isTrue();
        assertThat(PublicEndpoints.isPublic(HttpMethod.POST, "/api/ai/restaurants/" + ID + "/review-summary")).isFalse();
        assertThat(PublicEndpoints.isPublic(HttpMethod.GET, "/api/ai/restaurants/" + ID + "/review-summary/")).isFalse();
        assertThat(PublicEndpoints.isPublic(HttpMethod.GET, "/api/ai/restaurants/not-a-uuid/review-summary")).isFalse();
        assertThat(PublicEndpoints.isPublic(HttpMethod.GET, "/api/ai/reviews")).isFalse();
    }
}
