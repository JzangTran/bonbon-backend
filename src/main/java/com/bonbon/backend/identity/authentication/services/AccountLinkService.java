package com.bonbon.backend.identity.authentication.services;

import java.util.EnumSet;
import java.util.Optional;

import com.bonbon.backend.identity.authentication.models.Role;
import com.bonbon.backend.identity.authentication.dto.AccountLinkDtos;
import com.bonbon.backend.identity.authentication.entity.AuthProvider;
import com.bonbon.backend.identity.authentication.entity.User;
import com.bonbon.backend.identity.authentication.gateway.GoogleIdTokenVerifier;
import com.bonbon.backend.identity.authentication.gateway.GoogleIdentity;
import com.bonbon.backend.identity.authentication.repository.UserAuthProviderRepository;
import com.bonbon.backend.identity.authentication.repository.UserRepository;
import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.security.CurrentPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Links the customer account and the seller account of one person (flows/authentication/link-accounts.md). The two stay separate
 * accounts with their own passwords; a link only lets a signed-in session switch to the other without signing in again. Linking
 * needs proof of owning the other account, its password or a Google sign-in to it; either side may unlink at any time.
 */
@Service
public class AccountLinkService {

    private final AccountLinkStore store;
    private final UserRepository users;
    private final UserAuthProviderRepository providers;
    private final GoogleIdTokenVerifier google;
    private final LoginService login;

    AccountLinkService(AccountLinkStore store, UserRepository users, UserAuthProviderRepository providers, GoogleIdTokenVerifier google,
            LoginService login) {
        this.store = store;
        this.users = users;
        this.providers = providers;
        this.google = google;
        this.login = login;
    }

    /** Who is signed in; {@code availableRoles} holds the active role and, when linked, the role of the other account. */
    @Transactional(readOnly = true)
    public com.bonbon.backend.identity.authentication.dto.UserSummary summary(User user, Role active) {
        return store.summary(user, active);
    }

    @Transactional(readOnly = true)
    public AccountLinkDtos.Status status(CurrentPrincipal caller) {
        User me = appAccount(caller);
        Role otherRole = other(me.getAccountType());
        Optional<User> linked = store.linkedUser(me.getId());
        boolean exists = linked.isPresent() || users.findByEmailAndType(me.getEmail(), otherRole).isPresent();
        return new AccountLinkDtos.Status(linked.isPresent(), otherRole, exists, linked.map(User::getEmail).orElse(null));
    }

    @Transactional
    public AccountLinkDtos.Status link(CurrentPrincipal caller, AccountLinkDtos.Link request, String ip) {
        User me = appAccount(caller);
        Role otherRole = other(me.getAccountType());
        if (store.linkedAccount(me.getId()).isPresent()) {
            throw new BusinessException(HttpStatus.CONFLICT, "ALREADY_LINKED", "Tài khoản này đã được liên kết.");
        }
        User other;
        if (request.googleToken() != null && !request.googleToken().isBlank()) {
            other = byGoogle(me, otherRole, request.googleToken());
        } else if (request.password() != null && !request.password().isEmpty()) {
            if (users.findByEmailAndType(me.getEmail(), otherRole).isEmpty()) {
                throw otherNotFound(otherRole);
            }
            other = login.authenticate(me.getEmail(), request.password(), request.captchaToken(), ip, EnumSet.of(otherRole));
        } else {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "PROOF_REQUIRED",
                    "Nhập mật khẩu của tài khoản " + label(otherRole) + " hoặc đăng nhập tài khoản đó bằng Google.");
        }
        store.insert(me, other);
        return status(caller);
    }

    /** Links an account created from a signed-in session of the other one: the session already proves the same owner. */
    @Transactional
    public void linkNew(User existing, User created) {
        store.insert(existing, created);
    }

    @Transactional
    public void unlink(CurrentPrincipal caller) {
        User me = appAccount(caller);
        store.delete(me.getId());
    }

    private User byGoogle(User me, Role otherRole, String token) {
        if (!google.isEnabled()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "PROVIDER_NOT_SUPPORTED", "Phương thức đăng nhập này chưa được hỗ trợ.");
        }
        GoogleIdentity identity = google.verify(token).orElseThrow(() -> new BusinessException(HttpStatus.UNAUTHORIZED,
                "INVALID_OAUTH_TOKEN", "Phiên đăng nhập Google không hợp lệ hoặc đã hết hạn. Vui lòng thử lại."));
        Optional<User> signedInWithGoogle = providers.findByProviderIdentity(AuthProvider.GOOGLE, identity.subject()).stream()
                .map(p -> users.findById(p.getUserId()).orElse(null))
                .filter(u -> u != null && u.getAccountType() == otherRole)
                .findFirst();
        if (signedInWithGoogle.isPresent()) {
            return signedInWithGoogle.get();
        }
        // Google has verified that this person owns the email both accounts were registered with.
        if (identity.emailVerified() && me.getEmail().equalsIgnoreCase(identity.email())) {
            return users.findByEmailAndType(me.getEmail(), otherRole).filter(User::isEmailVerified)
                    .orElseThrow(() -> otherNotFound(otherRole));
        }
        throw otherNotFound(otherRole);
    }

    private User appAccount(CurrentPrincipal caller) {
        if (caller.isTeam()) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Phiên của tài khoản chính hoặc thành viên không liên kết được.");
        }
        User me = users.findById(caller.id()).orElseThrow();
        if (me.getAccountType() != Role.CUSTOMER && me.getAccountType() != Role.SELLER) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Chỉ tài khoản khách hàng và tài khoản bán hàng liên kết được với nhau.");
        }
        return me;
    }

    private static Role other(Role role) {
        return role == Role.CUSTOMER ? Role.SELLER : Role.CUSTOMER;
    }

    static String label(Role role) {
        return switch (role) {
            case CUSTOMER -> "khách hàng";
            case SELLER -> "bán hàng";
            case ADMIN -> "quản trị";
            case DEVELOPER -> "lập trình viên";
        };
    }

    private static BusinessException otherNotFound(Role role) {
        return new BusinessException(HttpStatus.NOT_FOUND, "OTHER_ACCOUNT_NOT_FOUND",
                "Không tìm thấy tài khoản " + label(role) + " của bạn để liên kết.");
    }
}
