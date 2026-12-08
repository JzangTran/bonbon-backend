package com.bonbon.backend.shared.insight;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClient;

/**
 * Calls insight over HTTP with the shared token. After a failure it stops asking for {@link #PAUSE}, so a dead insight costs one
 * timeout every half minute instead of one per home page.
 */
class HttpInsightClient implements InsightClient {

    static final Duration PAUSE = Duration.ofSeconds(30);
    private static final Logger log = LoggerFactory.getLogger(HttpInsightClient.class);

    private final RestClient http;
    private final Clock clock;
    private volatile Instant pausedUntil = Instant.MIN;

    HttpInsightClient(RestClient http, Clock clock) {
        this.http = http;
        this.clock = clock;
    }

    record RankRequest(UUID customerId, List<UUID> shopIds, Instant at) {
    }

    record RankedShop(UUID id, double score, List<UUID> dishes) {
    }

    record RankResponse(List<RankedShop> shops) {
    }

    @Override
    public Optional<HomeRanking> rankHome(UUID customerId, List<UUID> shopIds, Instant at) {
        if (shopIds.isEmpty() || clock.instant().isBefore(pausedUntil)) {
            return Optional.empty();
        }
        try {
            RankResponse response = http.post().uri("/rank/home").body(new RankRequest(customerId, shopIds, at)).retrieve().body(RankResponse.class);
            if (response == null || response.shops() == null) {
                return Optional.empty();
            }
            Map<UUID, Double> scores = new HashMap<>();
            Map<UUID, List<UUID>> dishes = new HashMap<>();
            for (RankedShop s : response.shops()) {
                if (s.id() == null || !Double.isFinite(s.score())) {
                    continue;
                }
                scores.put(s.id(), s.score());
                if (s.dishes() != null && !s.dishes().isEmpty()) {
                    dishes.put(s.id(), List.copyOf(s.dishes()));
                }
            }
            return Optional.of(new HomeRanking(scores, dishes));
        } catch (RuntimeException e) {
            pausedUntil = clock.instant().plus(PAUSE);
            log.warn("Insight did not rank the home page ({}); the usual order for the next {}s", e.getMessage(), PAUSE.toSeconds());
            return Optional.empty();
        }
    }
}
