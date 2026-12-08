package com.bonbon.backend.shared.ai;

import java.util.List;
import java.util.Map;

/**
 * A language model that answers a conversation with one JSON object shaped by {@code schema} (a JSON Schema). The model runs on
 * our own machine (Ollama), so no conversation leaves the server.
 */
public interface ChatModel {

    /** The model's JSON answer, as text. Throws {@link ChatModelUnavailableException} when the model is off, busy or fails. */
    String answer(List<Message> messages, Map<String, Object> schema);

    enum Role { SYSTEM, USER, ASSISTANT }

    record Message(Role role, String content) {
    }
}
