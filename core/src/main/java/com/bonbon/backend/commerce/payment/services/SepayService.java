package com.bonbon.backend.commerce.payment.services;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.bonbon.backend.commerce.payment.dto.SepayViews;
import com.bonbon.backend.shared.exception.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Confirms bank transfers by itself: SePay is linked to Bonbon's account (bonbon.payment.bank.*) and calls this webhook for each
 * incoming transfer. A transfer whose content carries {@code BONBON<number>} and covers the order total marks that order paid;
 * Bonbon then holds the money until the order is done (settlement). The webhook is trusted by its API key alone.
 */
@Service
public class SepayService {

    private static final Logger log = LoggerFactory.getLogger(SepayService.class);
    /** Banks drop or add spaces and dashes; the order number is the digits right after the prefix. */
    private static final Pattern CODE = Pattern.compile("BONBON[\\s\\-_.]*(\\d{1,18})", Pattern.CASE_INSENSITIVE);

    private final JdbcClient jdbc;
    private final PaymentOutcomes outcomes;
    private final String apiKey;

    SepayService(JdbcClient jdbc, PaymentOutcomes outcomes, @Value("${bonbon.payment.sepay.api-key:}") String apiKey) {
        this.jdbc = jdbc;
        this.outcomes = outcomes;
        this.apiKey = apiKey;
    }

    /**
     * One transaction from SePay. A wrong or missing key is refused; anything else is acknowledged, even a transfer that matches no
     * order, so SePay stops retrying. The same SePay id is handled once.
     */
    @Transactional
    public SepayViews.Ack receive(String authorization, SepayViews.Webhook hook) {
        if (apiKey.isBlank()) {
            throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "PAYMENTS_NOT_CONFIGURED", "Thanh toán chuyển khoản chưa được cấu hình.");
        }
        String given = authorization == null ? "" : authorization.replaceFirst("(?i)^\\s*apikey\\s+", "").strip();
        if (given.isEmpty() || !MessageDigest.isEqual(apiKey.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8))) {
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "SEPAY_UNAUTHORIZED", "Khoá webhook không đúng.");
        }
        if (hook == null || hook.id() == null || hook.transferAmount() == null) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "SEPAY_PAYLOAD_INVALID", "Thiếu mã giao dịch hoặc số tiền.");
        }
        boolean seen = jdbc.sql("select count(*) from payments.sepay_events where vendor_id is null and sepay_id = :i")
                .param("i", hook.id()).query(Long.class).single() > 0;
        if (seen) {
            return new SepayViews.Ack(true);
        }
        Long number = orderNumber(hook);
        String outcome;
        if (!"in".equalsIgnoreCase(hook.transferType())) {
            outcome = "OUTGOING";
        } else if (number == null) {
            outcome = "NO_CODE";
        } else {
            outcome = match(number, hook);
        }
        jdbc.sql("""
                insert into payments.sepay_events (vendor_id, sepay_id, amount, content, account_number, order_number, outcome)
                values (null, :i, :a, :c, :n, :o, :out) on conflict do nothing""")
                .param("i", hook.id()).param("a", hook.transferAmount())
                .param("c", truncate(hook.content(), 500)).param("n", truncate(hook.accountNumber(), 40))
                .param("o", number).param("out", outcome).update();
        if (!"PAID".equals(outcome) && !"OUTGOING".equals(outcome)) {
            log.info("SePay transfer {} not matched: {}", hook.id(), outcome);
        }
        return new SepayViews.Ack(true);
    }

    private String match(long number, SepayViews.Webhook hook) {
        PaymentOutcomes.Target target = outcomes.lockByOrderNumber(number).orElse(null);
        if (target == null) {
            return "NOT_FOUND";
        }
        if (hook.transferAmount() < target.amount()) {
            return "AMOUNT_SHORT";
        }
        return outcomes.apply(target, hook.id()) ? "PAID" : "ALREADY_PAID";
    }

    /** SePay's own {@code code} field when it was set up to read the BONBON prefix, otherwise the transfer content. */
    static Long orderNumber(SepayViews.Webhook hook) {
        for (String text : new String[] {hook.code(), hook.content()}) {
            if (text == null) {
                continue;
            }
            Matcher m = CODE.matcher(text);
            if (m.find()) {
                try {
                    return Long.parseLong(m.group(1));
                } catch (NumberFormatException e) {
                    return null;
                }
            }
        }
        return null;
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
