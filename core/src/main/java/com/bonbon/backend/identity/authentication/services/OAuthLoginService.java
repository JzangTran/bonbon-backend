package com.bonbon.backend.identity.authentication.services;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import com.bonbon.backend.identity.authentication.models.Role;
import com.bonbon.backend.identity.authentication.dto.LoginResponse;
import com.bonbon.backend.identity.authentication.dto.OAuthLoginRequest;
import com.bonbon.backend.identity.authentication.entity.AuthProvider;
import com.bonbon.backend.identity.authentication.entity.User;
import com.bonbon.backend.identity.authentication.entity.UserAuthProvider;
import com.bonbon.backend.identity.authentication.gateway.GoogleIdTokenVerifier;
import com.bonbon.backend.identity.authentication.gateway.GoogleIdentity;
import com.bonbon.backend.identity.authentication.repository.UserAuthProviderRepository;
import com.bonbon.backend.identity.authentication.repository.UserRepository;
import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.web.ClientContext;
import com.bonbon.backend.identity.legal.models.DocumentType;
import com.bonbon.backend.identity.legal.services.LegalConsentService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sign in with Google (flows/authentication/login-oauth.md) to the customer or the seller account named by the request; one Google
 * account may sign in to both accounts of its email. A provider identity seen before signs in directly; a new one either creates
 * an account of the requested role (consent required) or links to the account of that role that already owns its email, but only
 * after that account proves ownership with its password, never on a matching email alone. An account whose email was never verified has no owner to prove it, so
 * Google's verification of the address takes it over.
 */
@Service
public class OAuthLoginService {

    private static final Logger log = LoggerFactory.getLogger(OAuthLoginService.class);
    private static final Set<Role> APP_ROLES = EnumSet.of(Role.CUSTOMER, Role.SELLER);
    private static final String PRINCIPAL_TYPE = "USER";

    /** What the client must do before Google can be attached to the existing account with this email. */
    enum LinkMethod { PASSWORD, SIGN_IN_FIRST }

    private final GoogleIdTokenVerifier google;
    private final UserRepository users;
    private final UserAuthProviderRepository providers;
    private final LoginService login;
    private final LegalConsentService legal;

    OAuthLoginService(GoogleIdTokenVerifier google, UserRepository users, UserAuthProviderRepository providers,
            LoginService login, LegalConsentService legal) {
        this.google = google;
        this.users = users;
        this.providers = providers;
        this.login = login;
        this.legal = legal;
    }

    @Transactional
    public LoginResponse login(OAuthLoginRequest req, ClientContext client) {
        if (!google.isEnabled()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "PROVIDER_NOT_SUPPORTED",
                    "Phương thức đăng nhập này chưa được hỗ trợ.");
        }
        if (req.role() != null && !APP_ROLES.contains(req.role())) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "ROLE_NOT_SELF_REGISTERABLE",
                    "Không thể tự đăng ký tài khoản loại này.");
        }
        GoogleIdentity identity = google.verify(req.token()).orElseThrow(() -> new BusinessException(
                HttpStatus.UNAUTHORIZED, "INVALID_OAUTH_TOKEN",
                "Phiên đăng nhập Google không hợp lệ hoặc đã hết hạn. Vui lòng thử lại."));
        Instant authTime = Instant.now();
        List<User> known = providers.findByProviderIdentity(AuthProvider.GOOGLE, identity.subject()).stream()
                .flatMap(link -> users.findById(link.getUserId()).stream())
                .filter(u -> APP_ROLES.contains(u.getAccountType()))
                .toList();
        User user;
        if (req.role() != null) {
            user = known.stream().filter(u -> u.getAccountType() == req.role()).findFirst()
                    .map(u -> syncProfile(u, identity))
                    .orElseGet(() -> firstGoogleSignIn(identity, req, client));
        } else if (known.size() == 1) {
            user = syncProfile(known.get(0), identity);
        } else if (known.size() > 1) {
            throw roleRequired(known);
        } else {
            requireVerifiedEmail(identity);
            List<User> accounts = users.findAllByEmail(identity.email()).stream()
                    .filter(u -> APP_ROLES.contains(u.getAccountType())).toList();
            if (accounts.size() > 1) {
                throw roleRequired(accounts);
            }
            user = accounts.isEmpty() ? createIdentity(identity, req, client) : linkToExisting(accounts.get(0), identity, req, client);
        }
        return login.complete(user, authTime);
    }

    /** First Google sign-in to the account of {@code req.role()}: the account of that role with this email, or a new one. */
    private User firstGoogleSignIn(GoogleIdentity identity, OAuthLoginRequest req, ClientContext client) {
        requireVerifiedEmail(identity);
        return users.findByEmailAndType(identity.email(), req.role())
                .map(existing -> linkToExisting(existing, identity, req, client))
                .orElseGet(() -> createIdentity(identity, req, client));
    }

    private static void requireVerifiedEmail(GoogleIdentity identity) {
        if (!identity.emailVerified() || identity.email() == null) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "OAUTH_EMAIL_UNVERIFIED",
                    "Email của tài khoản Google này chưa được Google xác minh.");
        }
    }

    private static BusinessException roleRequired(List<User> accounts) {
        return new BusinessException(HttpStatus.CONFLICT, "ROLE_REQUIRED",
                "Email này có cả tài khoản khách hàng và tài khoản bán hàng. Hãy chọn tài khoản muốn đăng nhập.")
                .withProperty("roles", accounts.stream().map(u -> u.getAccountType().name()).sorted().toList());
    }

    private User createIdentity(GoogleIdentity identity, OAuthLoginRequest req, ClientContext client) {
        if (req.role() == null) {
            throw new BusinessException(HttpStatus.CONFLICT, "OAUTH_SIGNUP_REQUIRED",
                    "Chưa có tài khoản bonbon cho email này. Chọn vai trò và đồng ý điều khoản để tạo tài khoản.")
                    .withProperty("email", identity.email())
                    .withProperty("name", displayName(identity));
        }
        User user = new User(identity.email(), null, displayName(identity), req.role());
        user.markEmailVerified();
        user.setAvatarUrl(identity.pictureUrl());
        try {
            user = users.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException(HttpStatus.CONFLICT, "EMAIL_ALREADY_REGISTERED",
                    "Email này vừa được đăng ký. Vui lòng thử lại.");
        }
        List<DocumentType> required = new ArrayList<>(List.of(termsFor(req.role()), DocumentType.PRIVACY_POLICY));
        legal.recordAcceptance(PRINCIPAL_TYPE, user.getId(), required, req.acceptedDocumentIds(), req.marketingConsent(),
                client);
        providers.save(new UserAuthProvider(user.getId(), AuthProvider.GOOGLE, identity.subject()));
        return user;
    }

    private User linkToExisting(User existing, GoogleIdentity identity, OAuthLoginRequest req, ClientContext client) {
        if (!existing.isEmailVerified()) {
            return claimUnverified(existing, identity);
        }
        if (providers.isLinked(existing.getId(), AuthProvider.GOOGLE)) {
            throw linkRequired(LinkMethod.SIGN_IN_FIRST,
                    "Tài khoản bonbon có email này đã liên kết với một tài khoản Google khác. Hãy đăng nhập bằng tài khoản Google đó, hoặc bằng email và mật khẩu.");
        }
        if (!existing.hasPassword()) {
            throw linkRequired(LinkMethod.SIGN_IN_FIRST,
                    "Email này đã có tài khoản bonbon chưa đặt mật khẩu. Hãy đăng nhập bằng phương thức đã dùng trước đó, hoặc chọn Quên mật khẩu để đặt mật khẩu.");
        }
        if (req.password() == null || req.password().isEmpty()) {
            throw linkRequired(LinkMethod.PASSWORD,
                    "Email này đã có tài khoản bonbon. Nhập mật khẩu của tài khoản đó để liên kết với Google.");
        }
        // Same brute-force guard and CAPTCHA escalation as the password login form.
        User owner = login.authenticate(existing.getEmail(), req.password(), req.captchaToken(), client.ip(),
                EnumSet.of(existing.getAccountType()));
        providers.save(new UserAuthProvider(owner.getId(), AuthProvider.GOOGLE, identity.subject()));
        if (owner.getAvatarUrl() == null) {
            owner.setAvatarUrl(identity.pictureUrl());
        }
        return owner;
    }

    /**
     * The email was never verified, so whoever set its password may not own it (someone can pre-register another
     * person's address). Google has just proved the address belongs to the person signing in, so it becomes
     * verified, the unproven password is dropped and Google becomes the way in. A password can be set again with
     * "forgot password".
     */
    private User claimUnverified(User existing, GoogleIdentity identity) {
        existing.markEmailVerified();
        existing.setPasswordHash(null);
        if (existing.getAvatarUrl() == null) {
            existing.setAvatarUrl(identity.pictureUrl());
        }
        users.saveAndFlush(existing);
        providers.save(new UserAuthProvider(existing.getId(), AuthProvider.GOOGLE, identity.subject()));
        log.info("Unverified account {} claimed through Google; password removed", existing.getId());
        return existing;
    }

    /**
     * Keeps the email and avatar in step with Google. The name is not overwritten: the user may have
     * edited it in bonbon. An email that another account already owns is left unsynced for this sign-in.
     */
    private User syncProfile(User user, GoogleIdentity identity) {
        if (identity.pictureUrl() != null) {
            user.setAvatarUrl(identity.pictureUrl());
        }
        String email = identity.email();
        if (identity.emailVerified() && email != null && !email.equalsIgnoreCase(user.getEmail())) {
            boolean taken = users.findByEmailAndType(email, user.getAccountType()).filter(other -> !other.getId().equals(user.getId())).isPresent();
            if (taken) {
                log.warn("Google email of user {} is owned by another account; email not synced", user.getId());
            } else {
                user.changeEmail(email);
            }
        }
        return user;
    }

    private static BusinessException linkRequired(LinkMethod method, String message) {
        return new BusinessException(HttpStatus.CONFLICT, "ACCOUNT_EXISTS_LINK_REQUIRED", message)
                .withProperty("linkMethod", method.name());
    }

    private static String displayName(GoogleIdentity identity) {
        String name = identity.name() == null || identity.name().isBlank()
                ? identity.email().substring(0, identity.email().indexOf('@'))
                : identity.name().trim();
        return name.length() > 100 ? name.substring(0, 100) : name;
    }

    private static DocumentType termsFor(Role role) {
        return role == Role.SELLER ? DocumentType.SELLER_TERMS : DocumentType.CUSTOMER_TERMS;
    }
}
