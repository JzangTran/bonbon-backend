package com.bonbon.backend.commerce.grouporder.events;

import java.util.List;
import java.util.UUID;

/**
 * A group cart changed. {@code change} is {@code items}, {@code members} or {@code status}; {@code recipients} are the people to nudge
 * (live) and, when {@code title} is not null, to notify. Published inside the transaction; listeners react after commit.
 */
public record GroupCartChanged(UUID cartId, String change, List<UUID> recipients, String title, String body) {
}
