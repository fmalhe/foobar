package com.foobar.wallet.client;

import com.foobar.wallet.model.WalletBalance;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

@Component
public class RegressedWalletClient {

    private final RestTemplate restTemplate = new RestTemplate();
    private final String baseUrl;

    public RegressedWalletClient(@Value("${wallet.api.base-url}") String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public WalletBalance fetchRiskBalance(String walletId) {
        return restTemplate.getForObject(baseUrl + "/api/v1/wallets/" + walletId + "/risk", WalletBalance.class);
    }
}
