package com.bonbon.backend.identity.authentication.dto;

import java.util.Set;
import java.util.UUID;

import com.bonbon.backend.identity.authentication.models.Role;
import com.bonbon.backend.identity.authentication.entity.User;

/** Who is signed in, which role this session uses, and which roles it can switch to: its own and that of a linked account. */
public record UserSummary(UUID id, String email, String name, Role activeRole, Set<Role> availableRoles) {

    public static UserSummary of(User user, Role activeRole) {
        return of(user, activeRole, Set.of(activeRole));
    }

    public static UserSummary of(User user, Role activeRole, Set<Role> availableRoles) {
        return new UserSummary(user.getId(), user.getEmail(), user.getName(), activeRole, Set.copyOf(availableRoles));
    }
}
