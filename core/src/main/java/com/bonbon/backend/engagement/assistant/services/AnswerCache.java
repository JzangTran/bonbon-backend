package com.bonbon.backend.engagement.assistant.services;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

/**
 * The language model's recent answers, so the same question asked again about the same dishes is answered at once. Kept in memory
 * for half an hour; the key carries what the answer depended on (the question folded, and the dishes shown to the model).
 */
@Component
class AnswerCache {

    private static final Duration TTL = Duration.ofMinutes(30);
    private static final int MAX = 2_000;

    record Entry(String reply, List<UUID> dishIds, Instant expires) {
    }

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    Optional<Entry> get(String key, Instant now) {
        Entry e = entries.get(key);
        if (e == null || e.expires().isBefore(now)) {
            return Optional.empty();
        }
        return Optional.of(e);
    }

    void put(String key, String reply, List<UUID> dishIds, Instant now) {
        if (entries.size() >= MAX) {
            entries.values().removeIf(e -> e.expires().isBefore(now));
            if (entries.size() >= MAX) {
                entries.clear();
            }
        }
        entries.put(key, new Entry(reply, dishIds, now.plus(TTL)));
    }

    void clear() {
        entries.clear();
    }
}
