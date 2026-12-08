package com.bonbon.backend.shared.insight;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Core's way to the insight service (behaviour analysis, Python), which sits behind core on the private network. Every call may
 * come back empty: insight off, down, slow or answering nonsense. Callers then keep their usual behaviour; insight only ever makes
 * things more personal, never makes them work.
 */
public interface InsightClient {

    /**
     * Scores the shops of a customer's home page. Empty when insight cannot answer in time.
     */
    Optional<HomeRanking> rankHome(UUID customerId, List<UUID> shopIds, Instant at);

    /**
     * {@code scores}: higher first, missing means 0. {@code dishes}: per shop, the dishes that fit the customer best, best first
     * (only those with a reason to move up).
     */
    record HomeRanking(Map<UUID, Double> scores, Map<UUID, List<UUID>> dishes) {
    }
}
