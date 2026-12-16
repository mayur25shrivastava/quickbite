package com.quickbite.common.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import org.junit.jupiter.api.Test;

class TraceparentTest {

    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final String SPAN_ID = "00f067aa0ba902b7";

    private static Tracer tracerWithSpan(String traceId, String spanId, Boolean sampled) {
        Tracer tracer = mock(Tracer.class);
        Span span = mock(Span.class);
        TraceContext context = mock(TraceContext.class);
        when(tracer.currentSpan()).thenReturn(span);
        when(span.context()).thenReturn(context);
        when(context.traceId()).thenReturn(traceId);
        when(context.spanId()).thenReturn(spanId);
        when(context.sampled()).thenReturn(sampled);
        return tracer;
    }

    @Test
    void formatsTheW3cHeader() {
        assertThat(Traceparent.current(tracerWithSpan(TRACE_ID, SPAN_ID, true)))
                .isEqualTo("00-" + TRACE_ID + "-" + SPAN_ID + "-01");
    }

    @Test
    void keepsTheDecisionNotToSample() {
        assertThat(Traceparent.current(tracerWithSpan(TRACE_ID, SPAN_ID, false)))
                .isEqualTo("00-" + TRACE_ID + "-" + SPAN_ID + "-00");
    }

    @Test
    void anUnknownSamplingDecisionCountsAsSampled() {
        assertThat(Traceparent.current(tracerWithSpan(TRACE_ID, SPAN_ID, null))).endsWith("-01");
    }

    @Test
    void noTracerOrNoSpanGivesNull() {
        assertThat(Traceparent.current(null)).isNull();
        Tracer idle = mock(Tracer.class);
        when(idle.currentSpan()).thenReturn(null);
        assertThat(Traceparent.current(idle)).isNull();
    }

    @Test
    void ignoresContextsThatAreNotValidIds() {
        assertThat(Traceparent.current(tracerWithSpan("", "", true))).isNull();       // what a no-op tracer reports
        assertThat(Traceparent.current(tracerWithSpan("abc", SPAN_ID, true))).isNull(); // too short
        assertThat(Traceparent.current(tracerWithSpan(TRACE_ID.toUpperCase(), SPAN_ID, true))).isNull(); // W3C wants lower case
    }

    @Test
    void validatesStoredValues() {
        assertThat(Traceparent.isValid("00-" + TRACE_ID + "-" + SPAN_ID + "-01")).isTrue();
        assertThat(Traceparent.isValid(null)).isFalse();
        assertThat(Traceparent.isValid("garbage")).isFalse();
        assertThat(Traceparent.isValid("00-" + TRACE_ID + "-" + SPAN_ID)).isFalse();
    }
}
