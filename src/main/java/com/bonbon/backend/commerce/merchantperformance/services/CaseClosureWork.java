package com.bonbon.backend.commerce.merchantperformance.services;

import java.util.UUID;

import com.bonbon.backend.marketplace.merchantapproval.models.ClosureTally;
import com.bonbon.backend.marketplace.merchantapproval.services.ClosureWork;
import com.bonbon.backend.commerce.merchantperformance.services.MerchantCaseStatusService;
import org.springframework.stereotype.Component;

/** A closing shop must see its order cases and penalty appeals decided. */
@Component
class CaseClosureWork implements ClosureWork {

    private final MerchantCaseStatusService cases;

    CaseClosureWork(MerchantCaseStatusService cases) {
        this.cases = cases;
    }

    @Override
    public void count(UUID vendorId, ClosureTally tally) {
        tally.openCases(cases.openCases(vendorId));
        tally.pendingAppeals(cases.pendingAppeals(vendorId));
    }
}
