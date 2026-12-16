package com.quickbite.auth.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;

import io.restassured.http.ContentType;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * End-to-end test of the auth-service over real HTTP against a real PostgreSQL (Testcontainers; needs Docker).
 * Flyway creates the schema and Hibernate validates it, so this also proves migrations and entities agree.
 *
 * <p>Runs under {@code mvn verify} (failsafe picks up *IT classes).
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "app.jwt.secret=integration-test-secret-integration-test-1234",
            "app.jwt.issuer=quickbite-it",
            "app.bootstrap-admin.email=admin@it.local",
            "app.bootstrap-admin.password=Admin12345"
        })
@Testcontainers
class AuthControllerIT {

    private static final String PASSWORD = "Password123";

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @LocalServerPort
    int port;

    // ---------- helpers ----------

    private static String uniqueEmail() {
        return "user-" + UUID.randomUUID() + "@example.com";
    }

    private Response register(String email, String password, String role) {
        Map<String, Object> body = role == null
                ? Map.of("email", email, "password", password)
                : Map.of("email", email, "password", password, "role", role);
        return given().port(port).contentType(ContentType.JSON).body(body).post("/api/auth/register");
    }

    private Response login(String email, String password) {
        return given().port(port)
                .contentType(ContentType.JSON)
                .body(Map.of("email", email, "password", password))
                .post("/api/auth/login");
    }

    private Response refresh(String refreshToken) {
        return given().port(port)
                .contentType(ContentType.JSON)
                .body(Map.of("refreshToken", refreshToken))
                .post("/api/auth/refresh");
    }

    /** Registers a new customer and logs in; returns the token response. */
    private Response registerAndLogin() {
        String email = uniqueEmail();
        register(email, PASSWORD, null).then().statusCode(201);
        Response login = login(email, PASSWORD);
        login.then().statusCode(200);
        return login;
    }

    // ---------- health ----------

    @Test
    void healthEndpointIsUpAndPublic() {
        given().port(port).get("/actuator/health").then().statusCode(200).body("status", equalTo("UP"));
    }

    // ---------- register ----------

    @Test
    void registerCreatesACustomerAndNeverReturnsPasswordData() {
        String email = uniqueEmail();

        Response response = register(email, PASSWORD, null);

        response.then()
                .statusCode(201)
                .body("email", equalTo(email))
                .body("roles", equalTo(List.of("CUSTOMER")))
                .body("id", notNullValue())
                .body("$", not(hasKey("password")))
                .body("$", not(hasKey("passwordHash")));
        org.assertj.core.api.Assertions.assertThat(response.asString()).doesNotContain(PASSWORD);
    }

    @Test
    void registerNormalisesEmailAndRejectsDuplicatesIgnoringCase() {
        String email = uniqueEmail();
        register(email, PASSWORD, null).then().statusCode(201);

        register(email.toUpperCase(), PASSWORD, null)
                .then()
                .statusCode(409)
                .contentType(containsString("application/problem+json"))
                .body("detail", equalTo("Email is already registered"));
    }

    @Test
    void registerValidatesInput() {
        register("not-an-email", "short", null)
                .then()
                .statusCode(400)
                .contentType(containsString("application/problem+json"))
                .body("errors.email", notNullValue())
                .body("errors.password", notNullValue());
    }

    @Test
    void registerCannotCreateAnAdmin() {
        register(uniqueEmail(), PASSWORD, "ADMIN").then().statusCode(400);
    }

    @Test
    void registerAcceptsRestaurantOwnerRole() {
        register(uniqueEmail(), PASSWORD, "RESTAURANT_OWNER")
                .then()
                .statusCode(201)
                .body("roles", equalTo(List.of("RESTAURANT_OWNER")));
    }

    // ---------- login ----------

    @Test
    void loginReturnsBearerTokens() {
        Response login = registerAndLogin();

        login.then()
                .body("accessToken", notNullValue())
                .body("refreshToken", notNullValue())
                .body("tokenType", equalTo("Bearer"))
                .body("expiresInSeconds", equalTo(900));
    }

    @Test
    void loginWithWrongPasswordOrUnknownEmailGivesTheSame401() {
        String email = uniqueEmail();
        register(email, PASSWORD, null).then().statusCode(201);

        login(email, "WrongPassword1").then().statusCode(401).body("detail", equalTo("Invalid email or password"));
        login(uniqueEmail(), PASSWORD).then().statusCode(401).body("detail", equalTo("Invalid email or password"));
    }

    // ---------- /me and authorization ----------

    @Test
    void meReturnsTheCurrentUserWhenAuthenticated() {
        String email = uniqueEmail();
        register(email, PASSWORD, null).then().statusCode(201);
        String accessToken = login(email, PASSWORD).path("accessToken");

        given().port(port)
                .header("Authorization", "Bearer " + accessToken)
                .get("/api/auth/me")
                .then()
                .statusCode(200)
                .body("email", equalTo(email))
                .body("roles", equalTo(List.of("CUSTOMER")));
    }

    @Test
    void meWithoutTokenOrWithGarbageTokenIs401() {
        given().port(port).get("/api/auth/me").then()
                .statusCode(401)
                .contentType(containsString("application/problem+json"));

        given().port(port)
                .header("Authorization", "Bearer not-a-real-token")
                .get("/api/auth/me")
                .then()
                .statusCode(401);
    }

    @Test
    void adminEndpointIs403ForACustomerAnd200ForTheBootstrapAdmin() {
        String customerToken = registerAndLogin().path("accessToken");
        given().port(port)
                .header("Authorization", "Bearer " + customerToken)
                .get("/api/auth/admin/ping")
                .then()
                .statusCode(403)
                .contentType(containsString("application/problem+json"));

        String adminToken = login("admin@it.local", "Admin12345").path("accessToken");
        given().port(port)
                .header("Authorization", "Bearer " + adminToken)
                .get("/api/auth/admin/ping")
                .then()
                .statusCode(200)
                .body("scope", equalTo("admin"));

        given().port(port).get("/api/auth/admin/ping").then().statusCode(401);
    }

    // ---------- refresh token rotation ----------

    @Test
    void refreshIssuesNewTokensAndTheOldRefreshTokenStopsWorking() {
        Response login = registerAndLogin();
        String oldRefresh = login.path("refreshToken");

        Response refreshed = refresh(oldRefresh);
        refreshed.then().statusCode(200).body("accessToken", notNullValue());
        String newRefresh = refreshed.path("refreshToken");
        org.assertj.core.api.Assertions.assertThat(newRefresh).isNotEqualTo(oldRefresh);

        // The new access token works.
        given().port(port)
                .header("Authorization", "Bearer " + refreshed.path("accessToken"))
                .get("/api/auth/me")
                .then()
                .statusCode(200);

        // Re-using the old (already rotated) token is rejected.
        refresh(oldRefresh).then().statusCode(401);
    }

    @Test
    void reusingAnOldRefreshTokenAlsoRevokesTheNewOneBecauseTheftIsAssumed() {
        Response login = registerAndLogin();
        String first = login.path("refreshToken");

        String second = refresh(first).path("refreshToken"); // legitimate rotation
        refresh(first).then().statusCode(401); // attacker replays the stolen first token

        // The whole token family is now revoked, including the second token.
        refresh(second).then().statusCode(401);
    }

    @Test
    void refreshWithAnUnknownTokenIs401() {
        refresh("this-token-was-never-issued").then().statusCode(401);
    }

    @Test
    void refreshRequiresABody() {
        given().port(port)
                .contentType(ContentType.JSON)
                .body(Map.of())
                .post("/api/auth/refresh")
                .then()
                .statusCode(400);
    }
}
