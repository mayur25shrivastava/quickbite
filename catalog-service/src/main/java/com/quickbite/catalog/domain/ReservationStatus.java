package com.quickbite.catalog.domain;

public enum ReservationStatus {
    /** Stock is held for an open order. */
    RESERVED,
    /** The order was cancelled; the stock went back to available. */
    RELEASED,
    /** The order was fulfilled; the stock is gone for good. */
    COMMITTED
}
