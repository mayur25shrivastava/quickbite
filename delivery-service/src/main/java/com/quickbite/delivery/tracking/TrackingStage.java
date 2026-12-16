package com.quickbite.delivery.tracking;

/** The two legs of a delivery. The name is stored in {@code location_pings.stage} and sent in events. */
public enum TrackingStage {
    /** Courier assigned, heading to the restaurant. */
    TO_RESTAURANT,
    /** Order picked up, heading to the customer. */
    TO_CUSTOMER
}
