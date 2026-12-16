package com.quickbite.common.messaging;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import java.util.regex.Pattern;

/**
 * Reads the current trace position as a W3C {@code traceparent} string ("00-&lt;32 hex trace id&gt;-&lt;16 hex span id&gt;-&lt;flags&gt;")
 * so it can be stored next to an outbox row and restored when the row is published later.
 */
final class Traceparent {

    private static final Pattern VALID = Pattern.compile("00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}");

    private Traceparent() {
    }

    /** The traceparent of the span that is active on this thread, or null when there is none (or tracing is off). */
    static String current(Tracer tracer) {
        if (tracer == null) {
            return null;
        }
        Span span = tracer.currentSpan();
        return span == null ? null : of(span.context());
    }

    static String of(TraceContext context) {
        if (context == null) {
            return null;
        }
        String value = format(context.traceId(), context.spanId(), !Boolean.FALSE.equals(context.sampled()));
        return isValid(value) ? value : null;
    }

    static String format(String traceId, String spanId, boolean sampled) {
        return "00-" + traceId + "-" + spanId + "-" + (sampled ? "01" : "00");
    }

    static boolean isValid(String value) {
        return value != null && VALID.matcher(value).matches();
    }
}
