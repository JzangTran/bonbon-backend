package com.bonbon.backend.commerce.grouporder.services;

import java.time.Instant;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Locks group carts at their deadline and expires idle ones, every minute. Off in tests, which call {@link GroupCartService#runTimers}. */
@Component
@ConditionalOnProperty(name = "bonbon.order.timers.enabled", havingValue = "true", matchIfMissing = true)
class GroupCartJob {

    private final GroupCartService service;

    GroupCartJob(GroupCartService service) {
        this.service = service;
    }

    @Scheduled(fixedDelayString = "${bonbon.order.timers.interval:PT1M}", initialDelayString = "PT45S")
    void run() {
        service.runTimers(Instant.now());
    }
}
