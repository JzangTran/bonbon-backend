package com.bonbon.backend.shared.ai;

import java.net.http.HttpClient;
import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Which language model answers the dish assistant, {@code bonbon.ai.provider}: {@code ollama} (default, a local Ollama at
 * {@code bonbon.ai.ollama-url} running {@code bonbon.ai.model}), {@code none} (assistant off) or {@code fake} (tests and dev only).
 */
@Configuration(proxyBeanMethods = false)
class AiConfig {

    private static final Logger log = LoggerFactory.getLogger(AiConfig.class);

    @Bean
    ChatModel chatModel(@Value("${bonbon.ai.provider:ollama}") String provider,
            @Value("${bonbon.ai.ollama-url:http://localhost:11434}") String url,
            @Value("${bonbon.ai.model:qwen2.5:3b}") String model,
            @Value("${bonbon.ai.parallel:2}") int parallel,
            @Value("${bonbon.ai.timeout-seconds:90}") int timeoutSeconds) {
        return switch (provider) {
            case "none" -> new DisabledChatModel();
            case "fake" -> {
                log.warn("The dish assistant answers with the fake model");
                yield new FakeChatModel();
            }
            default -> {
                var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build());
                factory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));
                yield new OllamaChatModel(RestClient.builder().baseUrl(url).requestFactory(factory).build(), model, parallel);
            }
        };
    }
}
