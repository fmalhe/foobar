package com.foobar.wallet.client;

import com.foobar.wallet.model.KycStatus;
import com.foobar.wallet.model.LimitCheck;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.Map;

@Component
public class WalletComplianceClient {

    private final RestTemplate restTemplate;
    private final String baseUrl;

    public WalletComplianceClient(
            RestTemplateBuilder restTemplateBuilder,
            @Value("${wallet.api.base-url}") String baseUrl) {
        this.restTemplate = restTemplateBuilder.build();
        this.baseUrl = baseUrl;
    }

    public KycStatus getKycStatus(String walletId) {
        return restTemplate.getForObject(baseUrl + "/api/v1/wallets/{walletId}/kyc", KycStatus.class, walletId);
    }

    public LimitCheck checkLimit(String walletId, String currency) {
        return restTemplate.getForObject(
                baseUrl + "/api/v1/wallets/{walletId}/limits?currency={currency}",
                LimitCheck.class,
                Map.of("walletId", walletId, "currency", currency)
        );
    }
}
