package com.bonbon.backend.shared.insight;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * {@code bonbon.insight.url} empty (development, tests): no insight, every call is empty. Otherwise calls with
 * {@code bonbon.insight.token} in X-Internal-Token and a short timeout, since a person is waiting for the page.
 */
@Configuration
class InsightConfig {

    private static final Logger log = LoggerFactory.getLogger(InsightConfig.class);

    @Bean
    InsightClient insightClient(@Value("${bonbon.insight.url:}") String url, @Value("${bonbon.insight.token:}") String token,
            @Value("${bonbon.insight.timeout:PT0.8S}") Duration timeout, Clock clock) {
        if (url.isBlank()) {
            log.info("Insight is off (bonbon.insight.url is empty): the home page keeps its usual order");
            return (customer, shops, at) -> Optional.empty();
        }
        // HTTP/1.1: the JDK client otherwise offers an h2c upgrade, which uvicorn refuses and loses the body with
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofMillis(300)).build());
        factory.setReadTimeout(timeout);
        RestClient http = RestClient.builder().baseUrl(url).requestFactory(factory).defaultHeader("X-Internal-Token", token).build();
        return new HttpInsightClient(http, clock);
    }
}
