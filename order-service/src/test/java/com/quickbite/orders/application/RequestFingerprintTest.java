package com.quickbite.orders.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.quickbite.orders.api.dto.PlaceOrderRequest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RequestFingerprintTest {

    private static final UUID RESTAURANT = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID B = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    private static PlaceOrderRequest request(UUID restaurant, String address, PlaceOrderRequest.Line... lines) {
        return new PlaceOrderRequest(restaurant, List.of(lines), address, null);
    }

    @Test
    void sameRequestSameFingerprint() {
        String first = RequestFingerprint.of(request(RESTAURANT, "addr", new PlaceOrderRequest.Line(A, 2)));
        String second = RequestFingerprint.of(request(RESTAURANT, "addr", new PlaceOrderRequest.Line(A, 2)));

        assertThat(first).isEqualTo(second).hasSize(64).matches("[0-9a-f]{64}");
    }

    @Test
    void itemOrderDoesNotMatter() {
        String first = RequestFingerprint.of(
                request(RESTAURANT, "addr", new PlaceOrderRequest.Line(A, 1), new PlaceOrderRequest.Line(B, 2)));
        String second = RequestFingerprint.of(
                request(RESTAURANT, "addr", new PlaceOrderRequest.Line(B, 2), new PlaceOrderRequest.Line(A, 1)));

        assertThat(first).isEqualTo(second);
    }

    @Test
    void splitLinesEqualOneLine() {
        String split = RequestFingerprint.of(
                request(RESTAURANT, "addr", new PlaceOrderRequest.Line(A, 1), new PlaceOrderRequest.Line(A, 2)));
        String merged = RequestFingerprint.of(request(RESTAURANT, "addr", new PlaceOrderRequest.Line(A, 3)));

        assertThat(split).isEqualTo(merged);
    }

    @Test
    void surroundingSpacesInTheAddressDoNotMatter() {
        String padded = RequestFingerprint.of(request(RESTAURANT, "  addr  ", new PlaceOrderRequest.Line(A, 1)));
        String plain = RequestFingerprint.of(request(RESTAURANT, "addr", new PlaceOrderRequest.Line(A, 1)));

        assertThat(padded).isEqualTo(plain);
    }

    @Test
    void anyRealDifferenceChangesTheFingerprint() {
        String base = RequestFingerprint.of(request(RESTAURANT, "addr", new PlaceOrderRequest.Line(A, 1)));

        assertThat(RequestFingerprint.of(request(RESTAURANT, "addr", new PlaceOrderRequest.Line(A, 2)))).isNotEqualTo(base);
        assertThat(RequestFingerprint.of(request(RESTAURANT, "addr", new PlaceOrderRequest.Line(B, 1)))).isNotEqualTo(base);
        assertThat(RequestFingerprint.of(request(RESTAURANT, "other", new PlaceOrderRequest.Line(A, 1)))).isNotEqualTo(base);
        assertThat(RequestFingerprint.of(request(UUID.randomUUID(), "addr", new PlaceOrderRequest.Line(A, 1)))).isNotEqualTo(base);
    }
}
