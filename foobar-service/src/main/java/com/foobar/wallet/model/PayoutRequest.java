package com.foobar.wallet.model;

import java.math.BigDecimal;

public record PayoutRequest(BigDecimal amount, String currency) {
}
