package com.bonbon.backend.commerce.payment.services;

import com.bonbon.backend.shared.vietqr.VietQr;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The one bank account customers pay (bonbon.payment.bank.*). Bonbon holds the money until the order is done and the complaint
 * window has passed, then pays the shop (settlement). SePay is linked to this account and reports each incoming transfer.
 */
@Component
public class PlatformBankAccount {

    private final String bankName;
    private final String accountNumber;
    private final String holderName;
    private final String transferPrefix;

    PlatformBankAccount(@Value("${bonbon.payment.bank.name:}") String bankName, @Value("${bonbon.payment.bank.account-number:}") String accountNumber,
            @Value("${bonbon.payment.bank.holder-name:}") String holderName, @Value("${bonbon.payment.bank.transfer-prefix:}") String transferPrefix) {
        this.bankName = bankName;
        this.accountNumber = accountNumber;
        this.holderName = holderName;
        this.transferPrefix = transferPrefix == null || transferPrefix.isBlank() ? "" : transferPrefix.strip() + " ";
    }

    /** Whether an account is set and its bank is one VietQR knows. */
    public boolean configured() {
        return !accountNumber.isBlank() && VietQr.bank(bankName).isPresent();
    }

    /** What a payment of {@code amount} for order {@code number} looks like to the customer. */
    Details details(long orderNumber, int amount) {
        VietQr.Bank bank = VietQr.bank(bankName).orElseThrow(() -> new IllegalStateException("bonbon.payment.bank.name is not a bank VietQR knows"));
        String message = transferPrefix + "BONBON" + orderNumber;
        return new Details(bank.shortName(), bank.bin(), accountNumber, holderName, message, VietQr.payload(bank.bin(), accountNumber, amount, message));
    }

    record Details(String bankName, String bankBin, String accountNumber, String accountName, String message, String qrPayload) {
    }
}
