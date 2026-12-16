package com.quickbite.notification.store;

public enum NotificationStatus {
    /** Stored, not yet handed to the channel (or the channel failed and will be tried again). */
    PENDING,
    SENT,
    /** The channel failed too many times. */
    FAILED
}
