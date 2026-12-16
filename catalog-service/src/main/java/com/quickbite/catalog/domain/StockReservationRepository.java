package com.quickbite.catalog.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StockReservationRepository extends JpaRepository<StockReservation, UUID> {

    Optional<StockReservation> findByOrderIdAndItemId(UUID orderId, UUID itemId);

    List<StockReservation> findByOrderId(UUID orderId);
}
