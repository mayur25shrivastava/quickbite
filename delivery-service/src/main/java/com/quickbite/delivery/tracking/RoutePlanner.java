package com.quickbite.delivery.tracking;

import java.util.Random;
import java.util.UUID;

/**
 * Invents a believable route for an order. There is no map data and no courier app in this project, so the courier's
 * start, the restaurant and the customer are random points around a city centre. The points depend only on the order
 * id, so every instance (and every test) computes the same route for the same order.
 *
 * <p>Leg 1: courier start to restaurant. Leg 2: restaurant to customer. Each leg is {@code stepsPerLeg} equal steps.
 */
public final class RoutePlanner {

    private static final long START_SALT = 1;
    private static final long RESTAURANT_SALT = 2;
    private static final long CUSTOMER_SALT = 3;

    private final GeoPoint center;
    private final double spreadDegrees;
    private final int stepsPerLeg;

    public RoutePlanner(GeoPoint center, double spreadDegrees, int stepsPerLeg) {
        if (stepsPerLeg < 1) {
            throw new IllegalArgumentException("stepsPerLeg must be at least 1");
        }
        this.center = center;
        this.spreadDegrees = spreadDegrees;
        this.stepsPerLeg = stepsPerLeg;
    }

    public int stepsPerLeg() {
        return stepsPerLeg;
    }

    public GeoPoint courierStart(UUID orderId) {
        return point(orderId, START_SALT);
    }

    public GeoPoint restaurant(UUID orderId) {
        return point(orderId, RESTAURANT_SALT);
    }

    public GeoPoint customer(UUID orderId) {
        return point(orderId, CUSTOMER_SALT);
    }

    /**
     * The courier's position after {@code step} steps of the given stage ({@code 0} = start of the leg,
     * {@code stepsPerLeg} or more = arrived).
     */
    public GeoPoint position(UUID orderId, TrackingStage stage, int step) {
        GeoPoint from = stage == TrackingStage.TO_RESTAURANT ? courierStart(orderId) : restaurant(orderId);
        GeoPoint to = stage == TrackingStage.TO_RESTAURANT ? restaurant(orderId) : customer(orderId);
        double fraction = progress(step);
        return new GeoPoint(
                from.lat() + (to.lat() - from.lat()) * fraction,
                from.lng() + (to.lng() - from.lng()) * fraction);
    }

    /** 0.0 at the start of a leg, 1.0 when the leg is finished. */
    public double progress(int step) {
        return Math.min(1.0, Math.max(0, step) / (double) stepsPerLeg);
    }

    private GeoPoint point(UUID orderId, long salt) {
        // new Random(seed) is specified to give the same numbers for the same seed on every JVM.
        Random random = new Random(orderId.getMostSignificantBits() ^ (orderId.getLeastSignificantBits() * 31) ^ salt);
        double lat = center.lat() + (random.nextDouble() * 2 - 1) * spreadDegrees;
        double lng = center.lng() + (random.nextDouble() * 2 - 1) * spreadDegrees;
        return new GeoPoint(lat, lng);
    }
}
