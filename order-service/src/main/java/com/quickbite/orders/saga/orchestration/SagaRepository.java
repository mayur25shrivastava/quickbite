package com.quickbite.orders.saga.orchestration;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Storage of saga instances. An interface so the state machine can be unit-tested without a database. */
public interface SagaRepository {

    /** @return false if a saga for this order already exists (nothing is changed) */
    boolean insertIfAbsent(SagaInstance saga);

    /** Reads the saga and locks its row until the transaction ends, so two events for one order never run at once. */
    Optional<SagaInstance> lock(UUID orderId);

    void update(SagaInstance saga);

    /** Orders whose saga is still waiting and whose deadline is before {@code now} (not locked). */
    List<UUID> findTimedOut(Instant now, int limit);
}
