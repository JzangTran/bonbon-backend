package com.bonbon.backend.engagement.assistant.services;

/** Where an answer came from, fastest first. */
public enum AssistantSource {
    /** An answer an administrator saved for this question. */
    SAVED,
    /** Built at once from rules and data, without the language model. */
    RULE,
    /** The answer given to the same question a little earlier. */
    CACHE,
    /** The language model. */
    MODEL,
    /** The model was too slow or failed, so a rule answered instead. */
    FALLBACK
}
