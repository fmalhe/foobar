package com.foobar.wallet.model;

import java.math.BigDecimal;

public record HoldRequest(BigDecimal amount, String reason) {
}
