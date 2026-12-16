package com.quickbite.delivery.tracking;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.LocationUpdated;
import com.quickbite.common.events.Topics;
import com.quickbite.common.messaging.OutboxWriter;
import com.quickbite.delivery.application.DeliveryService;
import com.quickbite.delivery.config.TrackingProperties;
import com.quickbite.delivery.store.Delivery;
import com.quickbite.delivery.store.DeliveryStatus;
import com.quickbite.delivery.store.DeliveryStore;
import com.quickbite.delivery.store.LocationPing;
import com.quickbite.delivery.store.LocationPingStore;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Stands in for the courier's phone: every few seconds each active delivery gets one new position, which is stored
 * and published as {@code LocationUpdated} (through the outbox, in the same transaction as the ping).
 *
 * <p>A courier walks {@code stepsPerLeg} steps towards the restaurant, waits there until the pickup is confirmed
 * through the REST API, then walks the same number of steps towards the customer and waits for "deliver". Once a
 * leg is finished no more pings are written, so the table stays small.
 */
@Component
public class LocationSimulator {

    private static final Logger log = LoggerFactory.getLogger(LocationSimulator.class);

    private final DeliveryStore deliveries;
    private final LocationPingStore pings;
    private final OutboxWriter outbox;
    private final TransactionTemplate tx;
    private final TrackingProperties properties;
    private final RoutePlanner planner;

    public LocationSimulator(
            DeliveryStore deliveries,
            LocationPingStore pings,
            OutboxWriter outbox,
            TransactionTemplate tx,
            TrackingProperties properties) {
        this.deliveries = deliveries;
        this.pings = pings;
        this.outbox = outbox;
        this.tx = tx;
        this.properties = properties;
        this.planner = new RoutePlanner(
                new GeoPoint(properties.centerLat(), properties.centerLng()),
                properties.spreadDegrees(),
                properties.stepsPerLeg());
    }

    public RoutePlanner planner() {
        return planner;
    }

    @Scheduled(fixedDelayString = "${app.tracking.ping-interval-ms:3000}")
    public void tick() {
        if (!properties.simulatorEnabled()) {
            return;
        }
        try {
            pingActiveDeliveries();
        } catch (RuntimeException e) {
            // A failed tick must not stop the schedule; the next tick tries again.
            log.warn("Location simulator tick failed: {}", e.toString());
        }
    }

    /** Moves every active delivery one step. Returns how many pings were written. */
    public int pingActiveDeliveries() {
        Integer written = tx.execute(status -> {
            List<Delivery> active = deliveries.lockActive(properties.batchSize());
            int count = 0;
            for (Delivery delivery : active) {
                if (ping(delivery)) {
                    count++;
                }
            }
            return count;
        });
        return written == null ? 0 : written;
    }

    /** Deletes pings older than the retention period. Returns how many were deleted. */
    @Scheduled(fixedDelay = 600_000, initialDelay = 600_000)
    public int deleteOldPings() {
        int deleted = pings.deleteOlderThan(Instant.now().minus(properties.retention()));
        if (deleted > 0) {
            log.info("Deleted {} location pings older than {}", deleted, properties.retention());
        }
        return deleted;
    }

    /** Writes the next ping of a delivery unless its current leg is already finished. */
    private boolean ping(Delivery delivery) {
        TrackingStage stage = delivery.status() == DeliveryStatus.PICKED_UP
                ? TrackingStage.TO_CUSTOMER : TrackingStage.TO_RESTAURANT;
        int done = pings.countForStage(delivery.orderId(), stage.name());
        if (done >= planner.stepsPerLeg()) {
            return false;
        }
        int step = done + 1;
        GeoPoint position = planner.position(delivery.orderId(), stage, step);
        Instant now = Instant.now();
        LocationPing ping = new LocationPing(delivery.orderId(), delivery.courierId(), stage.name(),
                position.lat(), position.lng(), planner.progress(step), now);
        pings.insert(ping);
        outbox.append(Topics.LOCATION_UPDATED, EventEnvelope.of(EventTypes.LOCATION_UPDATED,
                delivery.orderId().toString(), DeliveryService.PRODUCER, null, null,
                new LocationUpdated(ping.orderId(), ping.courierId(), ping.stage(), ping.lat(), ping.lng(),
                        ping.progress(), now)));
        return true;
    }
}
