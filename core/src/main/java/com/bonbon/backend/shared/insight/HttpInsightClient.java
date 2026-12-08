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
    private final RestClient reports;
    private final Clock clock;
    private volatile Instant pausedUntil = Instant.MIN;

    /** {@code http} for what a page waits on (short timeout), {@code reports} for reports a person asked for (longer). */
    HttpInsightClient(RestClient http, RestClient reports, Clock clock) {
        this.http = http;
        this.reports = reports;
        this.clock = clock;
    }

    record TrendsRequest(UUID shopId, Instant from, Instant to, Instant previousFrom, Instant previousTo) {
    }

    /** No pause here: a report is asked for rarely and the person is told when it fails. */
    @Override
    public Optional<ShopTrends> shopTrends(UUID shopId, Instant from, Instant to, Instant previousFrom, Instant previousTo) {
        try {
            ShopTrends found = reports.post().uri("/trends/shop").body(new TrendsRequest(shopId, from, to, previousFrom, previousTo)).retrieve()
                    .body(ShopTrends.class);
            if (found == null || found.current() == null || found.previous() == null) {
                return Optional.empty();
            }
            return Optional.of(new ShopTrends(found.current(), found.previous(), listOf(found.dishes()), listOf(found.dayparts()),
                    listOf(found.sources()), listOf(found.terms())));
        } catch (RuntimeException e) {
            log.warn("Insight did not answer the shop trends ({})", e.getMessage());
            return Optional.empty();
        }
    }

    record AnomaliesRequest(Instant at) {
    }

    @Override
    public Optional<Anomalies> anomalies(Instant at) {
        try {
            Anomalies found = reports.post().uri("/anomalies").body(new AnomaliesRequest(at)).retrieve().body(Anomalies.class);
            if (found == null || found.since() == null) {
                return Optional.empty();
            }
            return Optional.of(new Anomalies(found.since(), found.until(), listOf(found.findings()).stream()
                    .map(f -> new Anomaly(f.kind(), f.subjectType(), f.subjectId(), f.subjectName(), f.metric(), f.day(), f.value(), f.expected(),
                            f.count(), listOf(f.accounts())))
                    .toList()));
        } catch (RuntimeException e) {
            log.warn("Insight did not answer the anomalies ({})", e.getMessage());
            return Optional.empty();
        }
    }

    private static <T> List<T> listOf(List<T> items) {
        return items == null ? List.of() : List.copyOf(items);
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
