package com.quickbite.delivery.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class RoutePlannerTest {

    private static final GeoPoint CENTER = new GeoPoint(22.7196, 75.8577);
    private static final double SPREAD = 0.03;

    private final RoutePlanner planner = new RoutePlanner(CENTER, SPREAD, 10);

    @Test
    void theSameOrderAlwaysGetsTheSameRoute() {
        UUID order = UUID.randomUUID();
        RoutePlanner other = new RoutePlanner(CENTER, SPREAD, 10);

        assertThat(other.restaurant(order)).isEqualTo(planner.restaurant(order));
        assertThat(other.customer(order)).isEqualTo(planner.customer(order));
        assertThat(other.courierStart(order)).isEqualTo(planner.courierStart(order));
    }

    @Test
    void differentOrdersGetDifferentRoutes() {
        assertThat(planner.restaurant(UUID.randomUUID())).isNotEqualTo(planner.restaurant(UUID.randomUUID()));
    }

    @Test
    void startRestaurantAndCustomerAreThreeDifferentPointsNearTheCentre() {
        UUID order = UUID.randomUUID();

        assertThat(planner.courierStart(order)).isNotEqualTo(planner.restaurant(order));
        assertThat(planner.restaurant(order)).isNotEqualTo(planner.customer(order));
        for (GeoPoint point : new GeoPoint[] {
            planner.courierStart(order), planner.restaurant(order), planner.customer(order)}) {
            assertThat(point.lat()).isBetween(CENTER.lat() - SPREAD, CENTER.lat() + SPREAD);
            assertThat(point.lng()).isBetween(CENTER.lng() - SPREAD, CENTER.lng() + SPREAD);
        }
    }

    @Test
    void theFirstLegWalksFromTheCourierStartToTheRestaurant() {
        UUID order = UUID.randomUUID();

        assertThat(planner.position(order, TrackingStage.TO_RESTAURANT, 0)).isEqualTo(planner.courierStart(order));
        assertThat(planner.position(order, TrackingStage.TO_RESTAURANT, 10)).isEqualTo(planner.restaurant(order));
    }

    @Test
    void theSecondLegWalksFromTheRestaurantToTheCustomer() {
        UUID order = UUID.randomUUID();

        assertThat(planner.position(order, TrackingStage.TO_CUSTOMER, 0)).isEqualTo(planner.restaurant(order));
        assertThat(planner.position(order, TrackingStage.TO_CUSTOMER, 10)).isEqualTo(planner.customer(order));
    }

    @Test
    void halfwayIsInTheMiddleAndNeverGoesPastTheDestination() {
        UUID order = UUID.randomUUID();
        GeoPoint from = planner.courierStart(order);
        GeoPoint to = planner.restaurant(order);

        GeoPoint half = planner.position(order, TrackingStage.TO_RESTAURANT, 5);

        assertThat(half.lat()).isCloseTo((from.lat() + to.lat()) / 2, within(1e-9));
        assertThat(half.lng()).isCloseTo((from.lng() + to.lng()) / 2, within(1e-9));
        assertThat(planner.position(order, TrackingStage.TO_RESTAURANT, 99)).isEqualTo(to);
    }

    @Test
    void progressGoesFromZeroToOneAndIsCapped() {
        assertThat(planner.progress(0)).isEqualTo(0.0);
        assertThat(planner.progress(1)).isEqualTo(0.1);
        assertThat(planner.progress(10)).isEqualTo(1.0);
        assertThat(planner.progress(50)).isEqualTo(1.0);
        assertThat(planner.progress(-3)).isEqualTo(0.0);
    }

    @Test
    void aLegNeedsAtLeastOneStep() {
        assertThatThrownBy(() -> new RoutePlanner(CENTER, SPREAD, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
