package com.foobar.wallet;

import com.github.tomakehurst.wiremock.junit.Stubbing;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;

final class WalletWireMockStubs {

    private WalletWireMockStubs() {
    }

    static void registerAll(Stubbing server) {
        server.stubFor(get(urlPathMatching("/api/v1/wallets/[^/]+/balance"))
                .willReturn(jsonOk("""
                        {"walletId":"w-ok","currency":"EUR","available":125.50}""")));

        server.stubFor(get(urlPathMatching("/api/v1/wallets/[^/]+/transactions"))
                .willReturn(jsonOk("""
                        {"walletId":"w-ok","currency":"USD","count":20}""")));

        server.stubFor(post(urlPathMatching("/api/v1/wallets/[^/]+/holds"))
                .willReturn(jsonOk("""
                        {"holdId":"h-901","walletId":"w-ok","status":"ACTIVE"}""")));

        server.stubFor(delete(urlPathMatching("/api/v1/wallets/[^/]+/holds/[^/]+"))
                .willReturn(aResponse().withStatus(204)));

        server.stubFor(get(urlPathMatching("/api/v1/wallets/[^/]+/transfers/[^/]+"))
                .willReturn(jsonOk("""
                        {"transferId":"tr-ok","walletId":"w-ok","status":"COMPLETED"}""")));

        server.stubFor(put(urlPathMatching("/api/v1/wallets/[^/]+/transfers/[^/]+/note"))
                .willReturn(aResponse().withStatus(200)));

        server.stubFor(post(urlPathMatching("/api/v1/wallets/[^/]+/beneficiaries/[^/]+/payouts"))
                .willReturn(jsonOk("""
                        {"transferId":"po-901","walletId":"w-ok","status":"SUBMITTED"}""")));

        server.stubFor(get(urlPathMatching("/api/v1/wallets/[^/]+/statements"))
                .willReturn(jsonOk("""
                        {"walletId":"w-ok","month":"2026-12","label":"ok","entries":12}""")));

        server.stubFor(post(urlPathMatching("/api/v1/wallets/[^/]+/statements/export"))
                .willReturn(jsonOk("""
                        {"exportId":"exp-901","format":"PDF"}""")));

        server.stubFor(get(urlPathMatching("/api/v1/wallets/[^/]+/kyc"))
                .willReturn(jsonOk("""
                        {"walletId":"w-ok","level":"TIER_2","verified":true}""")));

        server.stubFor(get(urlPathMatching("/api/v1/wallets/[^/]+/limits"))
                .willReturn(jsonOk("""
                        {"walletId":"w-ok","currency":"EUR","remaining":5000.00}""")));

        server.stubFor(get(urlPathMatching("/api/v1/wallets/[^/]+/audit/search"))
                .willReturn(jsonOk("""
                        {"walletId":"w-ok","totalHits":3}""")));

        server.stubFor(get(urlPathMatching("/api/v1/wallets/[^/]+/audit/\\d+"))
                .willReturn(jsonOk("""
                        {"walletId":"w-ok","reference":"REF-000042"}""")));

        server.stubFor(post(urlPathMatching("/api/v1/wallets/[^/]+/webhooks"))
                .willReturn(jsonOk("""
                        {"webhookId":"wh-901","walletId":"w-ok"}""")));
    }

    private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder jsonOk(String body) {
        return aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(body);
    }
}
