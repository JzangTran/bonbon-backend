package com.bonbon.backend.commerce.settlement.services;

import java.time.Instant;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Every morning (Vietnam time) asks for the payouts of shops that chose a daily or weekly schedule. Off in tests, which call it with their own time. */
@Component
@ConditionalOnProperty(name = "bonbon.settlement.payout-schedule.enabled", havingValue = "true", matchIfMissing = true)
class PayoutScheduleJob {

    private final PayoutService payouts;

    PayoutScheduleJob(PayoutService payouts) {
        this.payouts = payouts;
    }

    @Scheduled(cron = "${bonbon.settlement.payout-schedule.cron:0 0 9 * * *}", zone = "Asia/Ho_Chi_Minh")
    void run() {
        payouts.runScheduled(Instant.now());
    }
}
