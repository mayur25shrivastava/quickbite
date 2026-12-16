package com.quickbite.orders.application;

import com.quickbite.common.web.ApiException;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;

/** Validates the Idempotency-Key header: short, printable, no surprises in logs or the database. */
public final class IdempotencyKeys {

    public static final int MAX_LENGTH = 100;

    private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9._:-]{1," + MAX_LENGTH + "}");

    private IdempotencyKeys() {
    }

    /** Returns the key, or throws 400 if it is missing or malformed. */
    public static String validate(String key) {
        if (key == null || key.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The Idempotency-Key header is required");
        }
        if (!SAFE.matcher(key).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Idempotency-Key must be 1-" + MAX_LENGTH + " characters from A-Z a-z 0-9 . _ : -");
        }
        return key;
    }
}
