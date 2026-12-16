package com.quickbite.delivery.config;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * {@code app.tracking.*}: live tracking.
 *
 * @param simulatorEnabled  the courier location simulator (there is no real courier app yet); off in tests
 * @param pingIntervalMs    time between two simulated positions
 * @param stepsPerLeg       number of pings a courier needs for one leg (to the restaurant, then to the customer)
 * @param batchSize         at most this many deliveries are moved per tick
 * @param retention         pings older than this are deleted
 * @param heartbeatMs       a comment line is sent on every open stream this often so proxies keep it open
 * @param streamTimeout     a stream is closed after this long; the client reconnects (and gets a fresh snapshot)
 * @param centerLat         the simulated city centre
 * @param centerLng         the simulated city centre
 * @param spreadDegrees     restaurants and customers are placed within this many degrees of the centre
 */
@Validated
@ConfigurationProperties(prefix = "app.tracking")
public record TrackingProperties(
        @DefaultValue("true") boolean simulatorEnabled,
        @Min(100) @DefaultValue("3000") long pingIntervalMs,
        @Min(1) @DefaultValue("10") int stepsPerLeg,
        @Min(1) @DefaultValue("200") int batchSize,
        @NotNull @DefaultValue("PT24H") Duration retention,
        @Min(100) @DefaultValue("15000") long heartbeatMs,
        @NotNull @DefaultValue("PT30M") Duration streamTimeout,
        @DecimalMin("-90") @DecimalMax("90") @DefaultValue("22.7196") double centerLat,
        @DecimalMin("-180") @DecimalMax("180") @DefaultValue("75.8577") double centerLng,
        @DecimalMin("0.001") @DecimalMax("1") @DefaultValue("0.03") double spreadDegrees) {
}
