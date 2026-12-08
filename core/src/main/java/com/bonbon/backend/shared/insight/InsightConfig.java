package com.bonbon.backend.shared.insight;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * {@code bonbon.insight.url} empty (development, tests): no insight, every call is empty. Otherwise calls with
 * {@code bonbon.insight.token} in X-Internal-Token and a short timeout for what a page waits on (a person is waiting) and a longer one for reports.
 */
@Configuration
class InsightConfig {

    private static final Logger log = LoggerFactory.getLogger(InsightConfig.class);

    @Bean
    InsightClient insightClient(@Value("${bonbon.insight.url:}") String url, @Value("${bonbon.insight.token:}") String token,
            @Value("${bonbon.insight.timeout:PT0.8S}") Duration timeout, @Value("${bonbon.insight.report-timeout:PT10S}") Duration reportTimeout,
            Clock clock) {
        if (url.isBlank()) {
            log.info("Insight is off (bonbon.insight.url is empty): the home page keeps its usual order");
            return new Off();
        }
        // HTTP/1.1: the JDK client otherwise offers an h2c upgrade, which uvicorn refuses and loses the body with
        return new HttpInsightClient(client(url, token, timeout), client(url, token, reportTimeout), clock);
    }

    private static RestClient client(String url, String token, Duration timeout) {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofMillis(300)).build());
        factory.setReadTimeout(timeout);
        return RestClient.builder().baseUrl(url).requestFactory(factory).defaultHeader("X-Internal-Token", token).build();
    }

    /** Insight switched off: nothing to say. */
    static final class Off implements InsightClient {

        @Override
        public Optional<HomeRanking> rankHome(UUID customerId, List<UUID> shopIds, Instant at) {
            return Optional.empty();
        }

        @Override
        public Optional<ShopTrends> shopTrends(UUID shopId, Instant from, Instant to, Instant previousFrom, Instant previousTo) {
            return Optional.empty();
        }

        @Override
        public Optional<Anomalies> anomalies(Instant at) {
            return Optional.empty();
        }
    }
}
