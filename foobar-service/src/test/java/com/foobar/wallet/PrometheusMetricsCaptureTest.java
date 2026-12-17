package com.foobar.wallet;

import com.foobar.wallet.service.WalletWorkloadService;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureObservability
class PrometheusMetricsCaptureTest {

    private static final Pattern METRIC_VALUE_PATTERN = Pattern.compile("\\}\\s+([0-9]+(?:\\.[0-9]+)?)$");

    @RegisterExtension
    static WireMockExtension wireMock = WireMockExtension.newInstance()
            .options(WireMockConfiguration.wireMockConfig().dynamicPort())
            .build();

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("wallet.api.base-url", wireMock::baseUrl);
    }

    @LocalServerPort
    private int localServerPort;

    @Autowired
    private WalletWorkloadService workloadService;

    @BeforeEach
    void setupStubs() {
        wireMock.resetAll();
        WalletWireMockStubs.registerAll(wireMock);
    }

    @Test
    void capturesFullMigrationMetricsAndProvesBoundedCardinality() throws Exception {
        // Batch 1: 5 wallets x 14 endpoints = 70 outbound HTTP requests
        workloadService.runWorkload(1, 5);
        assertThat(wireMock.getAllServeEvents()).hasSize(70);

        List<String> batch1Lines = scrapeHttpClientRequestCountLines();
        long batch1RecordedCalls = sumCounts(batch1Lines);
        long batch1NoneUriSeries = batch1Lines.stream().filter(l -> l.contains("uri=\"none\"")).count();

        writeSnapshot(batch1Lines, 70, batch1RecordedCalls, batch1NoneUriSeries);

        assertThat(batch1RecordedCalls).isEqualTo(70L);
        assertThat(batch1Lines).hasSize(15);
        assertThat(batch1NoneUriSeries).isEqualTo(0L);
        for (String line : batch1Lines) {
            assertThat(line)
                    .doesNotContain("w-10")
                    .doesNotContain("tr-20")
                    .doesNotContain("h-30")
                    .doesNotContain("ben-40")
                    .doesNotContain("0000")
                    .doesNotContain("Q4 summary")
                    .doesNotContain("mobile app");
        }

        // Batch 2: 5 brand-new wallets (w-106..w-110), +70 outbound requests (140 total)
        // Cardinality must stay O(1) at 15 distinct series (0 new series added).
        workloadService.runWorkload(6, 5);
        assertThat(wireMock.getAllServeEvents()).hasSize(140);

        List<String> batch2Lines = scrapeHttpClientRequestCountLines();
        long batch2RecordedCalls = sumCounts(batch2Lines);
        long batch2NoneUriSeries = batch2Lines.stream().filter(l -> l.contains("uri=\"none\"")).count();

        assertThat(batch2RecordedCalls).isEqualTo(140L);
        assertThat(batch2Lines).hasSize(15);
        assertThat(batch2NoneUriSeries).isEqualTo(0L);
    }

    private List<String> scrapeHttpClientRequestCountLines() throws IOException, InterruptedException {
        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + localServerPort + "/actuator/prometheus"))
                .GET()
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertThat(response.statusCode()).isEqualTo(200);

        return response.body().lines()
                .filter(line -> line.startsWith("http_client_requests_seconds_count{"))
                .sorted(Comparator.naturalOrder())
                .toList();
    }

    private static long sumCounts(List<String> lines) {
        long total = 0L;
        for (String line : lines) {
            Matcher m = METRIC_VALUE_PATTERN.matcher(line);
            if (m.find()) {
                total += (long) Double.parseDouble(m.group(1));
            }
        }
        return total;
    }

    private static void writeSnapshot(
            List<String> lines,
            int wireMockCalls,
            long recordedCalls,
            long noneUriSeries) throws IOException {
        String outputProp = System.getProperty("metrics.output", "").trim();
        Path outputPath = outputProp.isEmpty()
                ? Path.of("target/prometheus-http-client-metrics.txt")
                : Path.of(outputProp);
        if (outputPath.getParent() != null) {
            Files.createDirectories(outputPath.getParent());
        }
        StringBuilder sb = new StringBuilder();
        sb.append("# total_outbound_wiremock_calls=").append(wireMockCalls).append('\n');
        sb.append("# total_recorded_micrometer_calls=").append(recordedCalls).append('\n');
        sb.append("# missing_uninstrumented_calls=").append(wireMockCalls - recordedCalls).append('\n');
        sb.append("# distinct_http_client_series=").append(lines.size()).append('\n');
        sb.append("# none_uri_series=").append(noneUriSeries).append('\n');
        for (String line : lines) {
            sb.append(line).append('\n');
        }
        Files.writeString(outputPath, sb.toString(), StandardCharsets.UTF_8);
    }
}
