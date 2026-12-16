package com.quickbite.catalog.api.dto;

import com.quickbite.catalog.domain.ReservationStatus;
import com.quickbite.catalog.domain.StockReservation;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

public record ReservationResponse(UUID orderId, List<Line> items) {

    public record Line(UUID itemId, int qty, ReservationStatus status) {
    }

    /** Lines are sorted by item id so the output is deterministic. */
    public static ReservationResponse of(UUID orderId, List<StockReservation> reservations) {
        List<Line> lines = reservations.stream()
                .sorted(Comparator.comparing(StockReservation::getItemId))
                .map(r -> new Line(r.getItemId(), r.getQty(), r.getStatus()))
                .toList();
        return new ReservationResponse(orderId, lines);
    }
}
