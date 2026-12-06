package com.bonbon.backend.identity.authentication.controller;

import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.identity.authentication.models.Role;
import com.bonbon.backend.shared.validation.RealEmail;
import com.bonbon.backend.shared.validation.PersonName;
import java.util.Map;
import java.util.UUID;

import com.bonbon.backend.identity.authentication.services.AdminAccountService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import com.bonbon.backend.shared.openapi.ApiError;
import com.bonbon.backend.shared.openapi.ApiTags;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = ApiTags.ADMIN_ADMINS, description = "Tạo tài khoản quản trị mới; người tạo cần quyền `admin:write`.")
@RestController
@RequestMapping("/api/accounts")
class AccountCreationController {

    record CreateAccountRequest(@NotBlank @RealEmail @Size(max = 255) String email, @NotBlank @Size(max = 100) @PersonName String name,
            @io.swagger.v3.oas.annotations.media.Schema(description = "Loại tài khoản cần tạo; hiện chỉ ADMIN.") Role role) {
    }

    private final AdminAccountService admins;

    AccountCreationController(AdminAccountService admins) {
        this.admins = admins;
    }

    /** The new administrator receives an email link to set their own password. */
    @Operation(operationId = "createAccount", summary = "Tạo tài khoản (quản trị viên)", description = "Người mới nhận email có liên kết để tự đặt mật khẩu lần đầu. Trả về id của tài khoản mới.")
    @ApiError(status = 409, code = "EMAIL_ALREADY_REGISTERED", when = "Email này đã là quản trị viên.")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('admin:write')")
    Map<String, UUID> create(@Valid @RequestBody CreateAccountRequest request) {
        if (request.role() != Role.ADMIN) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_ROLE", "Chỉ tạo được tài khoản quản trị (role ADMIN).");
        }
        return Map.of("id", admins.createAdmin(request.email(), request.name()));
    }
}
