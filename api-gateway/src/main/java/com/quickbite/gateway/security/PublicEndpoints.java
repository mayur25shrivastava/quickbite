package com.quickbite.gateway.security;

import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.http.HttpMethod;

/**
 * Endpoints reachable without a token. Everything else routed through the gateway requires a valid access token.
 *
 * <p>Matching is strict on method and path, so anything unexpected (a trailing slash, path tricks, upper-case
 * variants) is treated as protected: the list fails closed. Auth endpoints and dish search are an exact set; the
 * public reads are an exact list path plus patterns whose only variable part is a UUID.
 */
public final class PublicEndpoints {

    private static final Set<String> PUBLIC = Set.of(
            "POST /api/auth/register",
            "POST /api/auth/login",
            "POST /api/auth/refresh",
            "GET /api/catalog/restaurants",
            "GET /api/search");

    private static final String UUID_REGEX = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}";

    /** GET /api/catalog/restaurants/{uuid} and GET /api/catalog/restaurants/{uuid}/menu */
    private static final Pattern PUBLIC_CATALOG_READS =
            Pattern.compile("/api/catalog/restaurants/" + UUID_REGEX + "(/menu)?");

    /** GET /api/ai/restaurants/{uuid}/review-summary (the ai-service also marks it public). */
    private static final Pattern PUBLIC_REVIEW_SUMMARY =
            Pattern.compile("/api/ai/restaurants/" + UUID_REGEX + "/review-summary");

    private PublicEndpoints() {
    }

    public static boolean isPublic(HttpMethod method, String path) {
        if (method == null || path == null) {
            return false;
        }
        // CORS preflight requests never carry credentials. The CORS layer answers real preflights itself.
        if (HttpMethod.OPTIONS.equals(method)) {
            return true;
        }
        if (PUBLIC.contains(method.name() + " " + path)) {
            return true;
        }
        return HttpMethod.GET.equals(method)
                && (PUBLIC_CATALOG_READS.matcher(path).matches() || PUBLIC_REVIEW_SUMMARY.matcher(path).matches());
    }
}