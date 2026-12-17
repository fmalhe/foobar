package com.foobar.wallet.client;

import com.foobar.wallet.model.WebhookRegistration;
import com.foobar.wallet.model.WebhookRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;

@Component
public class WalletWebhookClient {

    private final RestTemplate restTemplate;
    private final String baseUrl;

    public WalletWebhookClient(
            RestTemplateBuilder restTemplateBuilder,
            @Value("${wallet.api.base-url}") String baseUrl) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(5));
        this.restTemplate = restTemplateBuilder
                .requestFactory(() -> factory)
                .build();
        this.baseUrl = baseUrl;
    }

    public WebhookRegistration registerWebhook(String walletId, WebhookRequest request) {
        return restTemplate.postForObject(
                baseUrl + "/api/v1/wallets/{walletId}/webhooks",
                request,
                WebhookRegistration.class, walletId
        );
    }
}
