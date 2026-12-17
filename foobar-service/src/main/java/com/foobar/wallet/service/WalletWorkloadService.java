package com.foobar.wallet.service;

import com.foobar.wallet.client.WalletAccountClient;
import com.foobar.wallet.client.WalletComplianceClient;
import com.foobar.wallet.client.WalletLegacyAuditClient;
import com.foobar.wallet.client.WalletStatementClient;
import com.foobar.wallet.client.WalletTransferClient;
import com.foobar.wallet.client.WalletWebhookClient;
import com.foobar.wallet.model.ExportRequest;
import com.foobar.wallet.model.HoldRequest;
import com.foobar.wallet.model.NoteRequest;
import com.foobar.wallet.model.PayoutRequest;
import com.foobar.wallet.model.WebhookRequest;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.Map;

@Service
public class WalletWorkloadService {

    private final WalletAccountClient accountClient;
    private final WalletTransferClient transferClient;
    private final WalletStatementClient statementClient;
    private final WalletComplianceClient complianceClient;
    private final WalletLegacyAuditClient legacyAuditClient;
    private final WalletWebhookClient webhookClient;

    public WalletWorkloadService(
            WalletAccountClient accountClient,
            WalletTransferClient transferClient,
            WalletStatementClient statementClient,
            WalletComplianceClient complianceClient,
            WalletLegacyAuditClient legacyAuditClient,
            WalletWebhookClient webhookClient) {
        this.accountClient = accountClient;
        this.transferClient = transferClient;
        this.statementClient = statementClient;
        this.complianceClient = complianceClient;
        this.legacyAuditClient = legacyAuditClient;
        this.webhookClient = webhookClient;
    }

    public Map<String, Object> runWorkload(int count) {
        return runWorkload(1, count);
    }

    public Map<String, Object> runWorkload(int startIndex, int count) {
        int totalCalls = 0;
        for (int i = startIndex; i < startIndex + count; i++) {
            String walletId = "w-" + (100 + i);
            String transferId = "tr-" + (200 + i);
            String holdId = "h-" + (300 + i);
            String beneficiaryId = "ben-" + (400 + i);
            String currency = (i % 2 == 0) ? "USD" : "EUR";
            String month = "2026-1" + (i % 2 == 0 ? "1" : "2");
            String label = "Q4 summary café";
            String channel = "mobile app";
            String priority = (i % 2 == 0) ? "HIGH" : "STANDARD";
            String format = (i % 2 == 0) ? "CSV" : "PDF";
            String query = "wire transfer";
            String status = (i % 2 == 0) ? "APPROVED" : null;

            accountClient.getBalance(walletId);
            accountClient.listTransactions(walletId, currency, 20);
            accountClient.createHold(walletId, new HoldRequest(BigDecimal.TEN, "escrow"));
            accountClient.releaseHold(walletId, holdId);

            transferClient.getTransfer(walletId, transferId);
            transferClient.updateTransferNote(walletId, transferId, channel, new NoteRequest("settled"));
            transferClient.executePayout(walletId, beneficiaryId, priority,
                    new PayoutRequest(BigDecimal.valueOf(50), currency));

            statementClient.getMonthlyStatement(walletId, month, label);
            statementClient.exportStatement(walletId, format, new ExportRequest(true));

            complianceClient.getKycStatus(walletId);
            complianceClient.checkLimit(walletId, currency);

            legacyAuditClient.searchAuditEvents(walletId, query, status);
            legacyAuditClient.getExternalReference(walletId, i);

            webhookClient.registerWebhook(walletId, new WebhookRequest("https://hooks.foobar.local/" + walletId));
            totalCalls += 14;
        }
        return Map.of("walletsProcessed", count, "outboundCalls", totalCalls);
    }
}
