package com.hetanshi.streamtube.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.hetanshi.streamtube.api.monitoring.BacklogMetrics;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.http.server.observation.ServerRequestObservationConvention;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

class MonitoringTest extends IntegrationTest {

    private static final String TRACE_ID = "0af7651916cd43dd8448eb211c80319c";

    @Autowired
    BacklogMetrics backlog;
    @Autowired
    ServerRequestObservationConvention convention;
    @Value("${local.management.port}")
    int managementPort;

    @Test
    void countsViewsAndTheWorkThatIsWaiting() throws Exception {
        Account owner = register();
        UUID id = video(owner, "PUBLIC", "READY");
        jdbc.sql("DELETE FROM pending_views").update();
        long uploaded = jdbc.sql("SELECT count(*) FROM videos WHERE status = 'UPLOADED'").query(Long.class).single();
        video(owner, "PUBLIC", "UPLOADED");
        double before = metric("streamtube_views_total{application=\"core-api\",result=\"counted\"}");

        mvc.perform(MockMvcRequestBuilders.post("/api/videos/{id}/views", id)).andExpect(status().isNoContent());
        mvc.perform(MockMvcRequestBuilders.post("/api/videos/{id}/views", id)).andExpect(status().isNoContent());
        backlog.refresh();

        assertThat(metric("streamtube_views_total{application=\"core-api\",result=\"counted\"}")).isEqualTo(before + 1);
        assertThat(metric("streamtube_views_waiting{application=\"core-api\"}")).isEqualTo(1);
        assertThat(metric("streamtube_videos_waiting{application=\"core-api\"}")).isEqualTo(uploaded + 1);
    }

    @Test
    void requestTimesAreGroupedByEndpointAndNotByVideo() throws Exception {
        UUID id = video(register(), "PUBLIC", "READY");
        mvc.perform(get("/api/videos/{id}", id)).andExpect(status().isOk());

        assertThat(scrape()).contains("http_server_requests_seconds_bucket", "uri=\"/api/videos/{id}\"")
                .doesNotContain(id.toString());
    }

    @Test
    void metricsAreNotServedOnThePublicPort() throws Exception {
        mvc.perform(as(register(), get("/actuator/prometheus"))).andExpect(status().isNotFound());
    }

    @Test
    void theTraceOfARequestIsSavedWithItsEvent() throws Exception {
        Account owner = register();
        UUID id = video(owner, "PUBLIC", "FAILED");
        jdbc.sql("UPDATE videos SET raw_key = 'raw/x' WHERE id = ?").param(id).update();

        mvc.perform(as(owner, MockMvcRequestBuilders.post("/api/videos/{id}/processing/retry", id))
                .header("traceparent", "00-" + TRACE_ID + "-b7ad6b7169203331-01")).andExpect(status().isAccepted());

        assertThat(jdbc.sql("SELECT traceparent FROM outbox WHERE aggregate_id = ?").param(id.toString())
                .query(String.class).single()).startsWith("00-" + TRACE_ID + "-");
    }

    @Test
    void privateLinksDoNotAppearInTraces() {
        assertThat(tracedAddress("/private/some-video/some-token/master.m3u8")).isEqualTo("/private/hidden");
        assertThat(tracedAddress("/api/trending")).isEqualTo("/api/trending");
    }

    private String tracedAddress(String path) {
        var context = new ServerRequestObservationContext(
                new MockHttpServletRequest("GET", path), new MockHttpServletResponse());
        var values = convention.getHighCardinalityKeyValues(context).stream().toList();
        assertThat(values).hasSize(1);
        return values.getFirst().getValue();
    }

    private double metric(String name) throws Exception {
        return scrape().lines().filter(line -> line.startsWith(name + " "))
                .mapToDouble(line -> Double.parseDouble(line.substring(name.length() + 1))).findFirst().orElseThrow();
    }

    private String scrape() throws Exception {
        try (HttpClient http = HttpClient.newHttpClient()) {
            HttpResponse<String> response = http.send(HttpRequest.newBuilder(
                    URI.create("http://127.0.0.1:" + managementPort + "/actuator/prometheus")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            return response.body();
        }
    }
}
