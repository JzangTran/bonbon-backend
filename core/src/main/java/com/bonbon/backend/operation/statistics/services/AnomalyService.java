package com.bonbon.backend.operation.statistics.services;

import java.time.Clock;

import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.insight.InsightClient;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Numbers that left their usual range, for the administrators (platform-statistics). Worked out by insight from the orders, the
 * accounts and the app activity; core only passes the clock and says so when insight cannot answer.
 */
@Service
public class AnomalyService {

    private final InsightClient insight;
    private final Clock clock;

    AnomalyService(InsightClient insight, Clock clock) {
        this.insight = insight;
        this.clock = clock;
    }

    public InsightClient.Anomalies anomalies() {
        return insight.anomalies(clock.instant()).orElseThrow(() -> new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "ANOMALIES_UNAVAILABLE",
                "Chưa xem được các điểm bất thường lúc này, hãy thử lại sau ít phút."));
    }
}
