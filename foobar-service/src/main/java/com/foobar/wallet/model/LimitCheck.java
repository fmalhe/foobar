package com.foobar.wallet.model;

import java.math.BigDecimal;

public record LimitCheck(String walletId, String currency, BigDecimal remaining) {
}
