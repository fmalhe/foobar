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
    void capturesAfterOpenRewritePrometheusHttpClientMetrics() throws Exception {
        workloadService.runWorkload(1, 5);
        assertThat(wireMock.getAllServeEvents()).hasSize(70);

        List<String> lines = scrapeHttpClientRequestCountLines();
        long recordedCalls = sumCounts(lines);
        long noneUriSeries = lines.stream().filter(l -> l.contains("uri=\"none\"")).count();

        writeSnapshot(lines, 70, recordedCalls, noneUriSeries);

        // Stage 2: WalletAccountClient (20 calls) is now instrumented and safe patterns use URI templates.
        // Only WalletWebhookClient (5 calls, flagged new RestTemplate(factory)) remains uninstrumented (65/70),
        // and only flagged WalletLegacyAuditClient methods retain uri="none" (1) and raw %06d IDs (5).
        assertThat(recordedCalls).isEqualTo(65L);
        assertThat(lines).hasSize(17);
        assertThat(noneUriSeries).isEqualTo(1L);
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
