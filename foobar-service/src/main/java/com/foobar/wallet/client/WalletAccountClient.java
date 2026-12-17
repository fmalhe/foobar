package com.foobar.wallet.client;

import com.foobar.wallet.model.HoldRequest;
import com.foobar.wallet.model.HoldResponse;
import com.foobar.wallet.model.TransactionPage;
import com.foobar.wallet.model.WalletBalance;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

@Component
public class WalletAccountClient {

    private final RestTemplate restTemplate;
    private final String baseUrl;

    public WalletAccountClient(@Value("${wallet.api.base-url}") String baseUrl, RestTemplateBuilder restTemplateBuilder) {
        this.baseUrl = baseUrl;
        this.restTemplate = restTemplateBuilder.build();
    }

    public WalletBalance getBalance(String walletId) {
        return restTemplate.getForObject(baseUrl + "/api/v1/wallets/{walletId}/balance", WalletBalance.class, walletId);
    }

    public TransactionPage listTransactions(String walletId, String currency, int limit) {
        return restTemplate.getForEntity(
                baseUrl + "/api/v1/wallets/{walletId}/transactions?currency={currency}&limit={limit}",
                TransactionPage.class, walletId, currency, limit
        ).getBody();
    }

    public HoldResponse createHold(String walletId, HoldRequest request) {
        return restTemplate.postForObject(
                baseUrl + "/api/v1/wallets/{walletId}/holds",
                request,
                HoldResponse.class, walletId
        );
    }

    public void releaseHold(String walletId, String holdId) {
        restTemplate.delete(baseUrl + "/api/v1/wallets/{walletId}/holds/{holdId}", walletId, holdId);
    }
}
