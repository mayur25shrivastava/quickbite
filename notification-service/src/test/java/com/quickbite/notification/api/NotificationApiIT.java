package com.quickbite.notification.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;

import com.quickbite.notification.support.AbstractNotificationIT;
import com.quickbite.notification.support.TestTokens;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The history endpoint with real JWTs and a real database. Runs under {@code mvn verify}. */
class NotificationApiIT extends AbstractNotificationIT {

    private void insert(UUID userId, String title, String status, Instant createdAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO notifications (id, user_id, order_id, type, channel, title, body, status, attempts, "
                        + "created_at, dedupe_key) VALUES (?, ?, ?, 'ORDER_CONFIRMED', 'PUSH', ?, 'body', ?, 0, ?, ?)",
                id, userId, UUID.randomUUID(), title, status, Timestamp.from(createdAt), "test:" + id);
    }

    @Test
    void historyIsRequiredToBeAuthenticated() {
        io.restassured.RestAssured.given().port(port).get("/api/notifications").then().statusCode(401);
    }

    @Test
    void userSeesOnlyTheirOwnNotificationsNewestFirst() {
        UUID me = UUID.randomUUID();
        UUID someoneElse = UUID.randomUUID();
        Instant now = Instant.now();
        insert(me, "older", "SENT", now.minusSeconds(60));
        insert(me, "newest", "PENDING", now);
        insert(me, "middle", "SENT", now.minusSeconds(30));
        insert(someoneElse, "not mine", "SENT", now);

        as(TestTokens.forUser(me, "CUSTOMER")).get("/api/notifications")
                .then().statusCode(200)
                .body("content.title", contains("newest", "middle", "older"))
                .body("totalElements", equalTo(3));
    }

    @Test
    void failedNotificationsAreNotShown() {
        UUID me = UUID.randomUUID();
        insert(me, "delivered", "SENT", Instant.now());
        insert(me, "channel gave up", "FAILED", Instant.now());

        as(TestTokens.forUser(me, "CUSTOMER")).get("/api/notifications")
                .then().statusCode(200)
                .body("content.title", contains("delivered"));
    }

    @Test
    void pagingWorks() {
        UUID me = UUID.randomUUID();
        Instant now = Instant.now();
        for (int i = 0; i < 5; i++) {
            insert(me, "n" + i, "SENT", now.minusSeconds(i));
        }

        as(TestTokens.forUser(me, "CUSTOMER")).queryParam("size", 2).queryParam("page", 1).get("/api/notifications")
                .then().statusCode(200)
                .body("content.title", contains("n2", "n3"))
                .body("totalElements", equalTo(5))
                .body("totalPages", equalTo(3));
    }

    @Test
    void aUserWithoutNotificationsGetsAnEmptyPage() {
        as(TestTokens.forUser(UUID.randomUUID(), "CUSTOMER")).get("/api/notifications")
                .then().statusCode(200)
                .body("content", empty())
                .body("totalElements", equalTo(0));
    }

    @Test
    void tooLargePageSizeIsRejected() {
        as(TestTokens.forUser(UUID.randomUUID(), "CUSTOMER")).queryParam("size", 51).get("/api/notifications")
                .then().statusCode(400);
    }
}
