package com.quickbite.catalog.application;

import com.quickbite.common.web.ApiException;
import java.util.UUID;
import org.springframework.http.HttpStatus;

/**
 * Not enough stock for an item. Still a 409 for the REST API, but its own type so the saga can tell "there really is
 * no stock" (answer with StockRejected) from other 409s such as "stock is being updated concurrently" (retry).
 */
public class InsufficientStockException extends ApiException {

    private final UUID itemId;

    public InsufficientStockException(UUID itemId) {
        super(HttpStatus.CONFLICT, "Insufficient stock for item " + itemId);
        this.itemId = itemId;
    }

    public UUID getItemId() {
        return itemId;
    }
}
