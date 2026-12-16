package com.quickbite.orders.application;

import com.quickbite.orders.api.dto.PlaceOrderRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * A SHA-256 fingerprint of what an order request MEANS. Two requests with the same fingerprint are the same request,
 * even if the items are listed in another order, a line is split in two, or the address has extra spaces around it.
 * The idempotency check compares fingerprints to tell "the client retried" from "the client reused a key by mistake".
 */
public final class RequestFingerprint {

    private RequestFingerprint() {
    }

    public static String of(PlaceOrderRequest request) {
        TreeMap<UUID, Integer> merged = new TreeMap<>();
        for (PlaceOrderRequest.Line line : request.items()) {
            merged.merge(line.itemId(), line.qty(), Integer::sum);
        }
        StringBuilder canonical = new StringBuilder();
        canonical.append("restaurant=").append(request.restaurantId()).append('\n');
        canonical.append("address=").append(request.deliveryAddress().trim()).append('\n');
        if (request.paymentMethod() != null) {
            canonical.append("payment=").append(request.paymentMethod()).append('\n');
        }
        for (Map.Entry<UUID, Integer> entry : merged.entrySet()) {
            canonical.append("item=").append(entry.getKey()).append(':').append(entry.getValue()).append('\n');
        }
        return sha256Hex(canonical.toString());
    }

    private static String sha256Hex(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
