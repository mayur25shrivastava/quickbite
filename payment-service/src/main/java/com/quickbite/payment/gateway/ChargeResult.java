package com.quickbite.payment.gateway;

/** The provider's answer to a charge. {@code reason} is set when declined. */
public record ChargeResult(boolean approved, String reason) {

    public static ChargeResult ok() {
    return new ChargeResult(true, null);
}

    public static ChargeResult declined(String reason) {
        return new ChargeResult(false, reason);
    }
}
