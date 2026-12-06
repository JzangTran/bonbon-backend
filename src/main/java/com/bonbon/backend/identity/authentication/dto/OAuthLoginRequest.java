package com.bonbon.backend.identity.authentication.dto;

import java.util.Set;
import java.util.UUID;

import com.bonbon.backend.identity.authentication.models.Role;
import com.bonbon.backend.identity.authentication.entity.AuthProvider;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * {@code token} is the provider ID token. {@code role} names the customer or the seller account to sign in to; with
 * {@code acceptedDocumentIds} it creates that account when the email has none of that role. {@code password} (and
 * {@code captchaToken} when asked) proves ownership of an existing email/password account to link to.
 */
public record OAuthLoginRequest(
        @NotNull AuthProvider provider,
        @NotBlank @Size(max = 4096) String token,
        Role role,
        Set<UUID> acceptedDocumentIds,
        Boolean marketingConsent,
        @Size(max = 100) String password,
        @Size(max = 4096) String captchaToken) {
}
