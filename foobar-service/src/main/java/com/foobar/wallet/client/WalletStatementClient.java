package com.foobar.wallet.client;

import com.foobar.wallet.model.ExportRequest;
import com.foobar.wallet.model.ExportResponse;
import com.foobar.wallet.model.StatementSummary;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

@Component
public class WalletStatementClient {

    private final RestTemplate restTemplate;
    private final String baseUrl;

    public WalletStatementClient(
            RestTemplateBuilder restTemplateBuilder,
            @Value("${wallet.api.base-url}") String baseUrl) {
        this.restTemplate = restTemplateBuilder.build();
        this.baseUrl = baseUrl;
    }

    public StatementSummary getMonthlyStatement(String walletId, String month, String label) {
        String url = UriComponentsBuilder.fromUriString(baseUrl)
                .path("/api/v1/wallets/{walletId}/statements")
                .queryParam("month", month)
                .queryParam("label", label)
                .buildAndExpand(walletId)
                .toUriString();
        return restTemplate.getForObject(url, StatementSummary.class);
    }

    public ExportResponse exportStatement(String walletId, String format, ExportRequest request) {
        String url = baseUrl + "/api/v1/wallets/" + walletId + "/statements/export?format=" + format;
        return restTemplate.postForEntity(url, request, ExportResponse.class).getBody();
    }
}
