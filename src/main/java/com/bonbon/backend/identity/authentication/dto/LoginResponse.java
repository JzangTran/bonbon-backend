package com.bonbon.backend.identity.authentication.dto;

import java.util.Set;

import com.bonbon.backend.identity.authentication.models.Role;
import com.fasterxml.jackson.annotation.JsonInclude;

/** Tokens of the account signed in, with who it is and the roles the session can switch to. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record LoginResponse(Set<Role> availableRoles, TokenResponse tokens, UserSummary user,
        @io.swagger.v3.oas.annotations.media.Schema(description = "true khi tài khoản đang chờ xoá và lần đăng nhập này đã huỷ việc xoá; rỗng trong các trường hợp khác.") Boolean deletionCancelled) {

    public static LoginResponse signedIn(TokenResponse tokens, UserSummary user) {
        return signedIn(tokens, user, false);
    }

    public static LoginResponse signedIn(TokenResponse tokens, UserSummary user, boolean deletionCancelled) {
        return new LoginResponse(user.availableRoles(), tokens, user, deletionCancelled ? Boolean.TRUE : null);
    }
}
