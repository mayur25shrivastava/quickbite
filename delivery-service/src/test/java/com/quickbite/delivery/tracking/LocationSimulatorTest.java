package com.quickbite.delivery.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.quickbite.common.events.Topics;
import com.quickbite.common.messaging.OutboxWriter;
import com.quickbite.delivery.config.TrackingProperties;
import com.quickbite.delivery.store.Delivery;
import com.quickbite.delivery.store.DeliveryStatus;
import com.quickbite.delivery.store.DeliveryStore;
import com.quickbite.delivery.store.LocationPing;
import com.quickbite.delivery.store.LocationPingStore;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LocationSimulatorTest {

    private static class PassThroughTx extends TransactionTemplate {
        @Override
        public <T> T execute(TransactionCallback<T> action) {
            return action.doInTransaction(null);
        }
    }

    private static final UUID ORDER = UUID.randomUUID();
    private static final UUID COURIER = UUID.randomUUID();

    @Mock
    private DeliveryStore deliveries;

    @Mock
    private LocationPingStore pings;

    @Mock
    private OutboxWriter outbox;

    private LocationSimulator simulator;

    private static TrackingProperties properties(boolean enabled) {
        return new TrackingProperties(enabled, 3000, 10, 200, Duration.ofHours(24), 15000, Duration.ofMinutes(30),
                22.7196, 75.8577, 0.03);
    }

    private static Delivery delivery(DeliveryStatus status) {
        return new Delivery(ORDER, UUID.randomUUID(), UUID.randomUUID(), COURIER, status);
    }

    @BeforeEach
    void setUp() {
        simulator = new LocationSimulator(deliveries, pings, outbox, new PassThroughTx(), properties(true));
    }

    @Test
    void anAssignedDeliveryTakesItsFirstStepTowardsTheRestaurant() {
        when(deliveries.lockActive(anyInt())).thenReturn(List.of(delivery(DeliveryStatus.ASSIGNED)));
        when(pings.countForStage(ORDER, "TO_RESTAURANT")).thenReturn(0);

        int written = simulator.pingActiveDeliveries();

        assertThat(written).isEqualTo(1);
        ArgumentCaptor<LocationPing> saved = ArgumentCaptor.forClass(LocationPing.class);
        verify(pings).insert(saved.capture());
        assertThat(saved.getValue().orderId()).isEqualTo(ORDER);
        assertThat(saved.getValue().courierId()).isEqualTo(COURIER);
        assertThat(saved.getValue().stage()).isEqualTo("TO_RESTAURANT");
        assertThat(saved.getValue().progress()).isEqualTo(0.1);
        GeoPoint expected = simulator.planner().position(ORDER, TrackingStage.TO_RESTAURANT, 1);
        assertThat(saved.getValue().lat()).isEqualTo(expected.lat());
        assertThat(saved.getValue().lng()).isEqualTo(expected.lng());
        verify(outbox).append(eq(Topics.LOCATION_UPDATED), any());
    }

    @Test
    void aPickedUpDeliveryHeadsForTheCustomerAndCountsItsOwnSteps() {
        when(deliveries.lockActive(anyInt())).thenReturn(List.of(delivery(DeliveryStatus.PICKED_UP)));
        when(pings.countForStage(ORDER, "TO_RESTAURANT")).thenReturn(10);
        when(pings.countForStage(ORDER, "TO_CUSTOMER")).thenReturn(4);

        simulator.pingActiveDeliveries();

        ArgumentCaptor<LocationPing> saved = ArgumentCaptor.forClass(LocationPing.class);
        verify(pings).insert(saved.capture());
        assertThat(saved.getValue().stage()).isEqualTo("TO_CUSTOMER");
        assertThat(saved.getValue().progress()).isEqualTo(0.5);
    }

    @Test
    void aFinishedLegIsNotPingedAgain() {
        when(deliveries.lockActive(anyInt())).thenReturn(List.of(delivery(DeliveryStatus.ASSIGNED)));
        when(pings.countForStage(ORDER, "TO_RESTAURANT")).thenReturn(10);

        int written = simulator.pingActiveDeliveries();

        assertThat(written).isZero();
        verify(pings, never()).insert(any());
        verify(outbox, never()).append(any(), any());
    }

    @Test
    void nothingActiveMeansNothingToDo() {
        when(deliveries.lockActive(anyInt())).thenReturn(List.of());

        assertThat(simulator.pingActiveDeliveries()).isZero();

        verify(pings, never()).insert(any());
    }

    @Test
    void theScheduledTickDoesNothingWhileTheSimulatorIsSwitchedOff() {
        LocationSimulator off = new LocationSimulator(deliveries, pings, outbox, new PassThroughTx(), properties(false));

        off.tick();

        verify(deliveries, never()).lockActive(anyInt());
    }

    @Test
    void aFailingTickDoesNotThrowSoTheScheduleKeepsRunning() {
        when(deliveries.lockActive(anyInt())).thenThrow(new IllegalStateException("db down"));

        simulator.tick();

        verify(pings, never()).insert(any());
    }

    @Test
    void oldPingsAreDeletedThroughTheStore() {
        when(pings.deleteOlderThan(any())).thenReturn(3);

        assertThat(simulator.deleteOldPings()).isEqualTo(3);
    }
}
