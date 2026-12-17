package com.foobar.wallet.model;

import java.math.BigDecimal;

public record WalletBalance(String walletId, String currency, BigDecimal available) {
}
