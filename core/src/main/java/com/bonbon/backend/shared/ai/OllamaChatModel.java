package com.bonbon.backend.shared.ai;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Ollama's {@code /api/chat} with structured output ({@code format} is the JSON Schema). A small model on a CPU answers one
 * request at a time in a few seconds, so only {@code parallel} requests go to it at once; the rest are turned away at once
 * rather than queued behind each other.
 */
class OllamaChatModel implements ChatModel {

    private static final Logger log = LoggerFactory.getLogger(OllamaChatModel.class);

    private final RestClient http;
    private final String model;
    private final Semaphore slots;

    OllamaChatModel(RestClient http, String model, int parallel) {
        this.http = http;
        this.model = model;
        this.slots = new Semaphore(parallel);
    }

    @Override
    public String answer(List<Message> messages, Map<String, Object> schema, int maxTokens) {
        if (!slots.tryAcquire()) {
            throw new ChatModelUnavailableException();
        }
        try {
            var body = Map.of(
                    "model", model,
                    "stream", false,
                    "format", schema,
                    "options", Map.of("temperature", 0.2, "num_ctx", 4096, "num_predict", maxTokens),
                    "messages", messages.stream().map(m -> Map.of("role", m.role().name().toLowerCase(), "content", m.content())).toList());
            ChatResponse response = http.post().uri("/api/chat").body(body).retrieve().body(ChatResponse.class);
            if (response == null || response.message() == null || response.message().content() == null) {
                throw new ChatModelUnavailableException();
            }
            return response.message().content();
        } catch (RestClientException e) {
            log.warn("Ollama request failed: {}", e.getMostSpecificCause().getMessage());
            throw new ChatModelUnavailableException();
        } finally {
            slots.release();
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ChatResponse(Content message) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Content(String content) {
    }
}
