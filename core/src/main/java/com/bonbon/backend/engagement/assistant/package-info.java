/**
 * "Hỏi AI", the customer's assistant: picks dishes nearby, tells about the shops around, the customer's latest order and how the app
 * works, mostly by rules and at once, with a small language model on our own server for the rest. Reads ordering through
 * {@link com.bonbon.backend.commerce.order.services.AssistantLookups}, shops through
 * {@link com.bonbon.backend.marketplace.merchant.services.ShopCatalogService} and help articles through the help chat. Administrators see
 * what it is asked and save answers for frequent questions.
 */
package com.bonbon.backend.engagement.assistant;
