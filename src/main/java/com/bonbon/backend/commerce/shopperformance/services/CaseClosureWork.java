package com.bonbon.backend.commerce.shopperformance.services;

import java.util.UUID;

import com.bonbon.backend.marketplace.merchantapproval.models.ClosureTally;
import com.bonbon.backend.marketplace.merchantapproval.services.ClosureWork;
import com.bonbon.backend.commerce.shopperformance.services.ShopCaseStatusService;
import org.springframework.stereotype.Component;

/** A closing shop must see its order cases and penalty appeals decided. */
@Component
class CaseClosureWork implements ClosureWork {

    private final ShopCaseStatusService cases;

    CaseClosureWork(ShopCaseStatusService cases) {
        this.cases = cases;
    }

    @Override
    public void count(UUID vendorId, ClosureTally tally) {
        tally.openCases(cases.openCases(vendorId));
        tally.pendingAppeals(cases.pendingAppeals(vendorId));
    }
}
