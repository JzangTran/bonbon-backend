package com.bonbon.backend.identity.authentication.dto;

import java.util.Set;
import java.util.UUID;

import com.bonbon.backend.identity.authentication.models.Role;
import com.bonbon.backend.identity.authentication.entity.User;

/** Who is signed in, which role this session uses, and which roles it can switch to: its own and that of a linked account. */
public record UserSummary(UUID id, String email, String name, Role activeRole, Set<Role> availableRoles,
        @io.swagger.v3.oas.annotations.media.Schema(description = "Chỉ có với phiên của tài khoản chính hoặc thành viên: ai đăng nhập, cửa hàng đang làm việc và các cửa hàng được chọn.")
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) TeamSession team) {

    public static UserSummary of(User user, Role activeRole) {
        return of(user, activeRole, Set.of(activeRole));
    }

    public static UserSummary of(User user, Role activeRole, Set<Role> availableRoles) {
        return new UserSummary(user.getId(), user.getEmail(), user.getName(), activeRole, Set.copyOf(availableRoles), null);
    }

    /** A main account or member. {@code kind} is MAIN_ACCOUNT or MEMBER; {@code shopId} null means the team console with no shop open. */
    public record TeamSession(String kind, UUID principalId, String login, String displayName, UUID shopId, String shopName,
            java.util.List<ShopChoice> shops, java.util.List<String> permissions) {
    }

    public record ShopChoice(UUID vendorId, String name, String status) {
    }
}
