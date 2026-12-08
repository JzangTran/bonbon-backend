package com.bonbon.backend.shared.ai;

import java.util.List;
import java.util.Map;

/** {@code bonbon.ai.provider=none}: the assistant is switched off on this server. */
class DisabledChatModel implements ChatModel {

    @Override
    public String answer(List<Message> messages, Map<String, Object> schema, int maxTokens) {
        throw new ChatModelUnavailableException();
    }
}
