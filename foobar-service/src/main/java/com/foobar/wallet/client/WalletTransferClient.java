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
                baseUrl + "/api/v1/wallets/{walletId}/transfers/{transferId}",
                TransferReceipt.class, walletId, transferId
        );
    }

    public void updateTransferNote(String walletId, String transferId, String channel, NoteRequest request) {
        restTemplate.put(
                baseUrl + "/api/v1/wallets/{walletId}/transfers/{transferId}/note?channel={channel}",
                request, walletId, transferId, channel
        );
    }

    public TransferReceipt executePayout(String walletId, String beneficiaryId, String priority, PayoutRequest request) {
        return restTemplate.exchange(
                baseUrl + "/api/v1/wallets/{walletId}/beneficiaries/{beneficiaryId}/payouts?priority={priority}",
                HttpMethod.POST,
                new HttpEntity<>(request),
                TransferReceipt.class, walletId, beneficiaryId, priority
        ).getBody();
    }
}
