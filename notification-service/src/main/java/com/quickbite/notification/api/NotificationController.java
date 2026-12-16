package com.quickbite.notification.api;

import com.quickbite.common.security.AuthenticatedUser;
import com.quickbite.notification.api.dto.NotificationPage;
import com.quickbite.notification.api.dto.NotificationResponse;
import com.quickbite.notification.store.NotificationStore;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The only API of the service: the signed-in user's own notification history. Nobody can read someone else's. */
@RestController
@RequestMapping("/api/notifications")
@Validated
public class NotificationController {

    private final NotificationStore store;

    public NotificationController(NotificationStore store) {
        this.store = store;
    }

    @GetMapping
    public NotificationPage history(
            Authentication authentication,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
        long total = store.countHistory(user.id());
        var items = store.history(user.id(), size, page * size).stream().map(NotificationResponse::from).toList();
        int totalPages = (int) ((total + size - 1) / size);
        return new NotificationPage(items, page, size, total, totalPages);
    }
}
