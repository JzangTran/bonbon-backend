package com.bonbon.backend.shared.ai;

/** The language model is switched off, unreachable, too slow or answered something unusable. */
public class ChatModelUnavailableException extends RuntimeException {

    public ChatModelUnavailableException() {
        super("The language model is not available");
    }
}
