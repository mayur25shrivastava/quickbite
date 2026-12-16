package com.quickbite.notification.api.dto;

import java.util.List;

/** A page of notifications, newest first. */
public record NotificationPage(List<NotificationResponse> content, int page, int size, long totalElements, int totalPages) {
}
