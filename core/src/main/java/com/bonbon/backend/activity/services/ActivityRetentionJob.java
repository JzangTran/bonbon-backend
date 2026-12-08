package com.bonbon.backend.activity.services;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Every night: forgets activity older than {@code bonbon.activity.retention} (180 days by default). */
@Component
@ConditionalOnProperty(name = "bonbon.activity.retention-job.enabled", havingValue = "true", matchIfMissing = true)
class ActivityRetentionJob {

    private static final Logger log = LoggerFactory.getLogger(ActivityRetentionJob.class);

    private final ActivityService activity;
    private final Duration retention;

    ActivityRetentionJob(ActivityService activity, @Value("${bonbon.activity.retention:P180D}") Duration retention) {
        this.activity = activity;
        this.retention = retention;
    }

    @Scheduled(cron = "0 40 3 * * *", zone = "Asia/Ho_Chi_Minh")
    void purge() {
        int total = 0;
        int removed;
        do {
            removed = activity.purgeOlderThan(retention);
            total += removed;
        } while (removed > 0);
        if (total > 0) {
            log.info("Removed {} activity events older than {}", total, retention);
        }
    }
}
