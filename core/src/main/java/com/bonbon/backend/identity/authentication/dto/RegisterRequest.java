package com.bonbon.backend.identity.authentication.dto;

import com.bonbon.backend.shared.validation.RealEmail;
import com.bonbon.backend.shared.validation.PersonName;
import java.util.Set;
import java.util.UUID;

import com.bonbon.backend.identity.authentication.models.Role;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * {@code password} is the new account's own; {@code name} is required when signed out (a signed-in caller's
 * name is the default). {@code acceptedDocumentIds} are the exact document versions shown on the form.
 */
public record RegisterRequest(
        @NotBlank @RealEmail @Size(max = 255) String email,
        @Size(min = 8, max = 100) String password,
        @Size(max = 100) @PersonName String name,
        @NotNull Role role,
        Set<UUID> acceptedDocumentIds,
        Boolean marketingConsent,
        @Size(max = 4096) String captchaToken) {
}
