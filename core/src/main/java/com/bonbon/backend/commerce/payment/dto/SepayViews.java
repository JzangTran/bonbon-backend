package com.bonbon.backend.commerce.payment.dto;

import java.time.Instant;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/** What SePay posts to Bonbon, and the answer. */
public final class SepayViews {

    private SepayViews() {
    }

    /** What SePay posts for each transaction (docs.sepay.vn, webhook). Unknown fields are ignored. */
    public record Webhook(Long id, String gateway, String transactionDate, String accountNumber, String code, String content,
            String transferType, Long transferAmount, String referenceCode) {
    }

    @Schema(name = "SepayAck")
    public record Ack(boolean success) {
    }
}
