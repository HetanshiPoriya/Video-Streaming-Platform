package com.hetanshi.streamtube.api.monitoring;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Lets work that is saved now and done later belong to the same trace. */
@Component
public class TraceContinuation {

    private static final String HEADER = "traceparent";

    private final Tracer tracer;
    private final Propagator propagator;

    public TraceContinuation(Tracer tracer, Propagator propagator) {
        this.tracer = tracer;
        this.propagator = propagator;
    }

    /** The current trace in the W3C format, or null outside of a trace. */
    public String current() {
        Span span = tracer.currentSpan();
        if (span == null) {
            return null;
        }
        Map<String, String> headers = new HashMap<>();
        propagator.inject(span.context(), headers, Map::put);
        return headers.get(HEADER);
    }

    /** @param traceparent what {@link #current()} returned earlier; null starts a new trace */
    public void resume(String traceparent, String name, Runnable work) {
        Map<String, String> headers = traceparent == null ? Map.of() : Map.of(HEADER, traceparent);
        Span span = propagator.extract(headers, Map::get).name(name).start();
        try (Tracer.SpanInScope scope = tracer.withSpan(span)) {
            work.run();
        } catch (RuntimeException e) {
            span.error(e);
            throw e;
        } finally {
            span.end();
        }
    }
}
