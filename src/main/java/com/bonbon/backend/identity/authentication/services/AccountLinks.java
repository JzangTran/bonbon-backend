package com.bonbon.backend.identity.authentication.services;

import java.util.Optional;
import java.util.UUID;

/**
 * The customer and seller accounts of one person are separate accounts, possibly with the same email. Their owner may link
 * the two so the apps switch between them without signing in again (flows/authentication/link-accounts.md).
 */
public interface AccountLinks {

    /** The account linked to this one, if any. */
    Optional<UUID> linkedAccount(UUID userId);

    /** One person behind both ids: the same account, two accounts of one email, or two linked accounts. */
    boolean samePerson(UUID a, UUID b);
}
