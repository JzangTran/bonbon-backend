package com.bonbon.backend.engagement.assistant.services;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Every night: forgets "Hỏi AI" questions older than {@code bonbon.assistant.retention} (180 days by default). */
@Component
@ConditionalOnProperty(name = "bonbon.assistant.retention-job.enabled", havingValue = "true", matchIfMissing = true)
class AssistantRetentionJob {

    private static final Logger log = LoggerFactory.getLogger(AssistantRetentionJob.class);

    private final AssistantRecordsService records;
    private final Duration retention;

    AssistantRetentionJob(AssistantRecordsService records, @Value("${bonbon.assistant.retention:P180D}") Duration retention) {
        this.records = records;
        this.retention = retention;
    }

    @Scheduled(cron = "0 50 3 * * *", zone = "Asia/Ho_Chi_Minh")
    void purge() {
        int total = 0;
        int removed;
        do {
            removed = records.purgeOlderThan(retention);
            total += removed;
        } while (removed > 0);
        if (total > 0) {
            log.info("Removed {} assistant questions older than {}", total, retention);
        }
    }
}
