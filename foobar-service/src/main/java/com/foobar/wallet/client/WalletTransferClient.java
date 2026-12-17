package com.foobar.wallet.client;

import com.foobar.wallet.model.NoteRequest;
import com.foobar.wallet.model.PayoutRequest;
import com.foobar.wallet.model.TransferReceipt;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

@Component
public class WalletTransferClient {

    private final RestTemplate restTemplate;
    private final String baseUrl;

    public WalletTransferClient(
            RestTemplateBuilder restTemplateBuilder,
            @Value("${wallet.api.base-url}") String baseUrl) {
        this.restTemplate = restTemplateBuilder.build();
        this.baseUrl = baseUrl;
    }

    public TransferReceipt getTransfer(String walletId, String transferId) {
        return restTemplate.getForObject(
                String.format("%s/api/v1/wallets/%s/transfers/%s", baseUrl, walletId, transferId),
                TransferReceipt.class
        );
    }

    public void updateTransferNote(String walletId, String transferId, String channel, NoteRequest request) {
        restTemplate.put(
                "%s/api/v1/wallets/%s/transfers/%s/note?channel=%s".formatted(baseUrl, walletId, transferId, channel),
                request
        );
    }

    public TransferReceipt executePayout(String walletId, String beneficiaryId, String priority, PayoutRequest request) {
        return restTemplate.exchange(
                String.format("%s/api/v1/wallets/%s/beneficiaries/%s/payouts?priority=%s", baseUrl, walletId, beneficiaryId, priority),
                HttpMethod.POST,
                new HttpEntity<>(request),
                TransferReceipt.class
        ).getBody();
    }
}
