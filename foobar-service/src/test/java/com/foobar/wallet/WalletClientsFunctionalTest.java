package com.foobar.wallet;

import com.foobar.wallet.client.WalletAccountClient;
import com.foobar.wallet.client.WalletComplianceClient;
import com.foobar.wallet.client.WalletLegacyAuditClient;
import com.foobar.wallet.client.WalletStatementClient;
import com.foobar.wallet.client.WalletTransferClient;
import com.foobar.wallet.client.WalletWebhookClient;
import com.foobar.wallet.model.AuditSearchResult;
import com.foobar.wallet.model.ExportRequest;
import com.foobar.wallet.model.ExportResponse;
import com.foobar.wallet.model.ExternalAuditRef;
import com.foobar.wallet.model.HoldRequest;
import com.foobar.wallet.model.HoldResponse;
import com.foobar.wallet.model.KycStatus;
import com.foobar.wallet.model.LimitCheck;
import com.foobar.wallet.model.NoteRequest;
import com.foobar.wallet.model.PayoutRequest;
import com.foobar.wallet.model.StatementSummary;
import com.foobar.wallet.model.TransactionPage;
import com.foobar.wallet.model.TransferReceipt;
import com.foobar.wallet.model.WalletBalance;
import com.foobar.wallet.model.WebhookRegistration;
import com.foobar.wallet.model.WebhookRequest;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.http.RequestMethod;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class WalletClientsFunctionalTest {

    @RegisterExtension
    static WireMockExtension wireMock = WireMockExtension.newInstance()
            .options(WireMockConfiguration.wireMockConfig().dynamicPort())
            .build();

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("wallet.api.base-url", wireMock::baseUrl);
    }

    @Autowired
    private WalletAccountClient accountClient;

    @Autowired
    private WalletTransferClient transferClient;

    @Autowired
    private WalletStatementClient statementClient;

    @Autowired
    private WalletComplianceClient complianceClient;

    @Autowired
    private WalletLegacyAuditClient legacyAuditClient;

    @Autowired
    private WalletWebhookClient webhookClient;

    @BeforeEach
    void setupStubs() {
        wireMock.resetAll();
        WalletWireMockStubs.registerAll(wireMock);
    }

    @Test
    void executesAllEndpointsWithIdenticalWirePathsAndUrlEncoding() {
        WalletBalance balance = accountClient.getBalance("wallet eu");
        assertThat(balance.available()).isEqualByComparingTo("125.50");

        TransactionPage txPage = accountClient.listTransactions("w-café", "EUR", 15);
        assertThat(txPage.count()).isEqualTo(20);

        HoldResponse hold = accountClient.createHold("w-101", new HoldRequest(BigDecimal.TEN, "escrow"));
        assertThat(hold.holdId()).isEqualTo("h-901");

        accountClient.releaseHold("w-101", "hold 1");

        TransferReceipt transfer = transferClient.getTransfer("w-101", "tr 201");
        assertThat(transfer.status()).isEqualTo("COMPLETED");

        transferClient.updateTransferNote("w-101", "tr-201", "mobile app", new NoteRequest("settled"));

        TransferReceipt payout = transferClient.executePayout(
                "w-101", "ben-401", "HIGH", new PayoutRequest(BigDecimal.valueOf(50), "USD"));
        assertThat(payout.status()).isEqualTo("SUBMITTED");

        StatementSummary statement = statementClient.getMonthlyStatement("w-101", "2026-12", "Q4 summary café");
        assertThat(statement.entries()).isEqualTo(12);

        ExportResponse export = statementClient.exportStatement("w-101", "CSV", new ExportRequest(true));
        assertThat(export.exportId()).isEqualTo("exp-901");

        KycStatus kyc = complianceClient.getKycStatus("w-101");
        assertThat(kyc.verified()).isTrue();

        LimitCheck limit = complianceClient.checkLimit("w-101", "EUR");
        assertThat(limit.remaining()).isEqualByComparingTo("5000.00");

        AuditSearchResult searchNoStatus = legacyAuditClient.searchAuditEvents("w-101", "wire transfer", null);
        assertThat(searchNoStatus.totalHits()).isEqualTo(3);

        AuditSearchResult searchWithStatus = legacyAuditClient.searchAuditEvents("w-101", "wire transfer", "APPROVED");
        assertThat(searchWithStatus.totalHits()).isEqualTo(3);

        ExternalAuditRef auditRef = legacyAuditClient.getExternalReference("w-101", 42);
        assertThat(auditRef.reference()).isEqualTo("REF-000042");

        WebhookRegistration webhook = webhookClient.registerWebhook(
                "w-101", new WebhookRequest("https://hooks.foobar.local/w-101"));
        assertThat(webhook.webhookId()).isEqualTo("wh-901");

        List<ServeEvent> events = wireMock.getAllServeEvents();
        assertThat(events).hasSize(15);

        // WireMock returns serve events in reverse chronological order; inspect by URL + method
        assertRecorded(events, RequestMethod.GET, "/api/v1/wallets/wallet%20eu/balance");
        assertRecorded(events, RequestMethod.GET, "/api/v1/wallets/w-caf%C3%A9/transactions?currency=EUR&limit=15");
        assertRecordedWithBody(events, RequestMethod.POST, "/api/v1/wallets/w-101/holds", "escrow");
        assertRecorded(events, RequestMethod.DELETE, "/api/v1/wallets/w-101/holds/hold%201");
        assertRecorded(events, RequestMethod.GET, "/api/v1/wallets/w-101/transfers/tr%20201");
        assertRecordedWithBody(events, RequestMethod.PUT, "/api/v1/wallets/w-101/transfers/tr-201/note?channel=mobile%20app", "settled");
        assertRecordedWithBody(events, RequestMethod.POST, "/api/v1/wallets/w-101/beneficiaries/ben-401/payouts?priority=HIGH", "\"USD\"");
        assertRecorded(events, RequestMethod.GET, "/api/v1/wallets/w-101/statements?month=2026-12&label=Q4%20summary%20caf%C3%A9");
        assertRecordedWithBody(events, RequestMethod.POST, "/api/v1/wallets/w-101/statements/export?format=CSV", "includePending");
        assertRecorded(events, RequestMethod.GET, "/api/v1/wallets/w-101/kyc");
        assertRecorded(events, RequestMethod.GET, "/api/v1/wallets/w-101/limits?currency=EUR");
        assertRecorded(events, RequestMethod.GET, "/api/v1/wallets/w-101/audit/search?q=wire%20transfer");
        assertRecorded(events, RequestMethod.GET, "/api/v1/wallets/w-101/audit/search?q=wire%20transfer&status=APPROVED");
        assertRecorded(events, RequestMethod.GET, "/api/v1/wallets/w-101/audit/000042");
        assertRecordedWithBody(events, RequestMethod.POST, "/api/v1/wallets/w-101/webhooks", "hooks.foobar.local");
    }

    @Test
    void encodesReservedCharactersSafelyInUriTemplates() {
        statementClient.getMonthlyStatement("w-101", "2026-12", "A&B=C+100%");
        transferClient.updateTransferNote("w-101", "tr-201", "web+app&v=2", new NoteRequest("ok"));
        legacyAuditClient.searchAuditEvents("w-101", "fee=10%&tax+2", "APPROVED");

        List<ServeEvent> events = wireMock.getAllServeEvents();
        assertThat(events).hasSize(3);

        // RestTemplate's DefaultUriBuilderFactory (RFC 3986) encodes '&', '=', and '%',
        // while keeping '+' as a valid RFC 3986 query sub-delimiter.
        assertRecorded(events, RequestMethod.GET, "/api/v1/wallets/w-101/statements?month=2026-12&label=A%26B%3DC+100%25");
        assertRecordedWithBody(events, RequestMethod.PUT, "/api/v1/wallets/w-101/transfers/tr-201/note?channel=web+app%26v%3D2", "ok");
        assertRecorded(events, RequestMethod.GET, "/api/v1/wallets/w-101/audit/search?q=fee%3D10%25%26tax+2&status=APPROVED");
    }

    private static void assertRecorded(List<ServeEvent> events, RequestMethod method, String expectedUrl) {
        boolean matched = events.stream()
                .anyMatch(e -> e.getRequest().getMethod().equals(method)
                        && e.getRequest().getUrl().equals(expectedUrl));
        assertThat(matched)
                .as("Expected %s %s in WireMock serve events: %s",
                        method, expectedUrl,
                        events.stream().map(e -> e.getRequest().getMethod() + " " + e.getRequest().getUrl()).toList())
                .isTrue();
    }

    private static void assertRecordedWithBody(
            List<ServeEvent> events,
            RequestMethod method,
            String expectedUrl,
            String expectedBodySubstring) {
        boolean matched = events.stream()
                .anyMatch(e -> e.getRequest().getMethod().equals(method)
                        && e.getRequest().getUrl().equals(expectedUrl)
                        && e.getRequest().getBodyAsString().contains(expectedBodySubstring));
        assertThat(matched)
                .as("Expected %s %s with body containing '%s'", method, expectedUrl, expectedBodySubstring)
                .isTrue();
    }
}
