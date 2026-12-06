package com.bonbon.backend.commerce.settlement.services;

import java.util.UUID;

import com.bonbon.backend.marketplace.merchantapproval.models.ClosureTally;
import com.bonbon.backend.marketplace.merchantapproval.services.ClosureWork;
import com.bonbon.backend.commerce.settlement.services.ShopBalancesService;
import org.springframework.stereotype.Component;

/** A closing shop must have nothing held for cases and a ledger at zero. */
@Component
class BalanceClosureWork implements ClosureWork {

    private final ShopBalancesService balances;

    BalanceClosureWork(ShopBalancesService balances) {
        this.balances = balances;
    }

    @Override
    public void count(UUID vendorId, ClosureTally tally) {
        tally.heldForCases(balances.heldForCases(vendorId));
        tally.balance(balances.balance(vendorId));
    }
}
