package com.foobar.wallet.client;

import com.foobar.wallet.model.ExportRequest;
import com.foobar.wallet.model.ExportResponse;
import com.foobar.wallet.model.StatementSummary;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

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
        return restTemplate.getForObject(baseUrl + "/api/v1/wallets/{walletId}/statements?month={month}&label={label}", StatementSummary.class, walletId, month, label);
    }

    public ExportResponse exportStatement(String walletId, String format, ExportRequest request) {
        return restTemplate.postForEntity(baseUrl + "/api/v1/wallets/{walletId}/statements/export?format={format}", request, ExportResponse.class, walletId, format).getBody();
    }
}
