package com.quickbite.delivery.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.quickbite.common.web.ApiException;
import com.quickbite.delivery.api.dto.TrackingSnapshot;
import com.quickbite.delivery.config.TrackingProperties;
import com.quickbite.delivery.store.Delivery;
import com.quickbite.delivery.store.DeliveryStatus;
import com.quickbite.delivery.store.DeliveryStore;
import com.quickbite.delivery.store.LocationPing;
import com.quickbite.delivery.store.LocationPingStore;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TrackingServiceTest {

    private static final UUID ORDER = UUID.randomUUID();
    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final UUID COURIER = UUID.randomUUID();

    @Mock
    private DeliveryStore deliveries;

    @Mock
    private LocationPingStore pings;

    private TrackingHub hub;
    private TrackingService service;

    @BeforeEach
    void setUp() {
        hub = new TrackingHub();
        TrackingProperties properties = new TrackingProperties(false, 3000, 10, 200, Duration.ofHours(24), 15000,
                Duration.ofMinutes(30), 22.7196, 75.8577, 0.03);
        service = new TrackingService(deliveries, pings, hub, properties);
        when(deliveries.findByOrder(ORDER)).thenReturn(Optional.of(delivery(DeliveryStatus.ASSIGNED)));
        when(pings.latest(ORDER)).thenReturn(Optional.empty());
    }

    private static Delivery delivery(DeliveryStatus status) {
        return new Delivery(ORDER, UUID.randomUUID(), CUSTOMER, COURIER, status);
    }

    @Test
    void theCustomerSeesTheLastKnownPosition() {
        Instant at = Instant.parse("2026-01-01T10:00:00Z");
        when(pings.latest(ORDER)).thenReturn(Optional.of(
                new LocationPing(ORDER, COURIER, "TO_RESTAURANT", 22.71, 75.85, 0.3, at)));

        TrackingSnapshot snapshot = service.snapshot(ORDER, CUSTOMER);

        assertThat(snapshot.status()).isEqualTo("ASSIGNED");
        assertThat(snapshot.stage()).isEqualTo("TO_RESTAURANT");
        assertThat(snapshot.lat()).isEqualTo(22.71);
        assertThat(snapshot.progress()).isEqualTo(0.3);
        assertThat(snapshot.updatedAt()).isEqualTo(at);
    }

    @Test
    void beforeTheFirstPingThereIsAStatusButNoPosition() {
        TrackingSnapshot snapshot = service.snapshot(ORDER, CUSTOMER);

        assertThat(snapshot.status()).isEqualTo("ASSIGNED");
        assertThat(snapshot.lat()).isNull();
        assertThat(snapshot.lng()).isNull();
        assertThat(snapshot.stage()).isNull();
    }

    @Test
    void anotherCustomerGetsNotFoundForSnapshotAndStream() {
        UUID stranger = UUID.randomUUID();

        assertThatThrownBy(() -> service.snapshot(ORDER, stranger))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> service.stream(ORDER, stranger)).isInstanceOf(ApiException.class);
        assertThat(hub.subscriberCount(ORDER)).isZero();
    }

    @Test
    void anUnknownOrderIsNotFound() {
        assertThatThrownBy(() -> service.snapshot(UUID.randomUUID(), CUSTOMER))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void openingAStreamRegistersItWithTheHub() {
        assertThat(service.stream(ORDER, CUSTOMER)).isNotNull();

        assertThat(hub.subscriberCount(ORDER)).isEqualTo(1);
    }
}
