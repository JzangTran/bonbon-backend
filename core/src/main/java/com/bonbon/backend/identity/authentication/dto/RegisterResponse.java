package com.bonbon.backend.identity.authentication.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * VERIFICATION_SENT: new account, check your email. ACCOUNT_LINKED: registered from a signed-in session of the other role; the new
 * account is verified and linked, and {@code tokens} are its own.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RegisterResponse(Status status, TokenResponse tokens) {

    public enum Status { VERIFICATION_SENT, ACCOUNT_LINKED }
}
