package com.bonbon.backend.engagement.assistant.services;

/** What a question to "Hỏi AI" is about, as the rules read it; kept with every question so administrators see what the assistant is used for. */
public enum AssistantIntent {
    /** "Xin chào", "hi". */
    GREETING,
    /** "Cảm ơn", "ok". */
    THANKS,
    /** "Tạm biệt". */
    GOODBYE,
    /** "Bạn là ai", "bạn làm được gì". */
    ABOUT,
    /** "Nãy tôi hỏi gì". */
    HISTORY,
    /** The customer's own orders. */
    MY_ORDER,
    /** A shop near the customer: hours, delivery fee, minimum order, distance, rating. */
    SHOP_INFO,
    /** How the app works, answered from a help-centre article. */
    APP_HELP,
    /** What to eat. */
    DISH,
    /** Anything else; the language model answers, inside the assistant's scope. */
    OTHER
}
