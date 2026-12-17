package com.foobar.wallet.client;

import com.foobar.wallet.model.AuditSearchResult;
import com.foobar.wallet.model.ExternalAuditRef;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;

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
        UriComponentsBuilder builder = UriComponentsBuilder.fromUriString(baseUrl)
                .path("/api/v1/wallets/{walletId}/audit/search")
                .queryParam("q", query);
        if (status != null) {
            builder.queryParam("status", status);
        }
        URI uri = builder.buildAndExpand(walletId).encode().toUri();
        return /*~~(REVIEW[RestTemplate]: Pre-built URI/RequestEntity bypasses RestTemplate URI template metrics (recorded as uri="none"); migrate manually to a String URI template)~~>*/restTemplate.exchange(uri, HttpMethod.GET, HttpEntity.EMPTY, AuditSearchResult.class).getBody();
    }

    public ExternalAuditRef getExternalReference(String walletId, int sequenceNumber) {
        return /*~~(REVIEW[RestTemplate]: Unsupported format specifier (%06d) in URL; migrate manually)~~>*/restTemplate.getForObject(
                String.format("%s/api/v1/wallets/%s/audit/%06d", baseUrl, walletId, sequenceNumber),
                ExternalAuditRef.class
        );
    }
}
