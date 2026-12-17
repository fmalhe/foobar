package com.foobar.wallet.client;

import com.foobar.wallet.model.AuditSearchResult;
import com.foobar.wallet.model.ExternalAuditRef;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

@Component
public class WalletLegacyAuditClient {

    private final RestTemplate restTemplate;
    private final String baseUrl;

    public WalletLegacyAuditClient(
            RestTemplateBuilder restTemplateBuilder,
            @Value("${wallet.api.base-url}") String baseUrl) {
        this.restTemplate = restTemplateBuilder.build();
        this.baseUrl = baseUrl;
    }

    public AuditSearchResult searchAuditEvents(String walletId, String query, String status) {
        if (status == null) {
            return restTemplate.getForObject(
                    baseUrl + "/api/v1/wallets/{walletId}/audit/search?q={q}",
                    AuditSearchResult.class, walletId, query
            );
        }
        return restTemplate.getForObject(
                baseUrl + "/api/v1/wallets/{walletId}/audit/search?q={q}&status={status}",
                AuditSearchResult.class, walletId, query, status
        );
    }

    public ExternalAuditRef getExternalReference(String walletId, int sequenceNumber) {
        String paddedSequence = "%06d".formatted(sequenceNumber);
        return restTemplate.getForObject(
                baseUrl + "/api/v1/wallets/{walletId}/audit/{sequence}",
                ExternalAuditRef.class, walletId, paddedSequence
        );
    }
}
