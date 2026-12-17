package com.foobar.wallet.model;

public record KycStatus(String walletId, String level, boolean verified) {
}
