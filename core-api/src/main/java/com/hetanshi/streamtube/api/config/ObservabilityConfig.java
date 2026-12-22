package com.hetanshi.streamtube.api.config;

import io.micrometer.common.KeyValue;
import io.micrometer.tracing.exporter.SpanExportingPredicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.DefaultServerRequestObservationConvention;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.http.server.observation.ServerRequestObservationConvention;

@Configuration
public class ObservabilityConfig {

    /** The address of a private video opens it, so it must not be readable in the tracing system. */
    @Bean
    ServerRequestObservationConvention requestConvention() {
        return new DefaultServerRequestObservationConvention() {
            @Override
            protected KeyValue httpUrl(ServerRequestObservationContext context) {
                KeyValue url = super.httpUrl(context);
                return url.getValue().startsWith("/private/") ? KeyValue.of(url.getKey(), "/private/hidden") : url;
            }
        };
    }

    /** Jobs run every few seconds and mostly find nothing to do. Their timings are still in the metrics. */
    @Bean
    SpanExportingPredicate withoutScheduledJobs() {
        return span -> span.getName() == null || !span.getName().startsWith("task ");
    }
}
