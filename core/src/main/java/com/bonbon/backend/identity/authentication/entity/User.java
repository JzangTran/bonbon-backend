package com.bonbon.backend.identity.authentication.entity;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

import com.bonbon.backend.identity.authentication.models.Role;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

@Entity
@Table(schema = "identity", name = "users")
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, columnDefinition = "text")
    private String email;

    @Column(name = "password_hash", columnDefinition = "text")
    private String passwordHash;

    @Column(nullable = false, columnDefinition = "text")
    private String name;

    @Column(columnDefinition = "text")
    private String phone;

    @Column(name = "avatar_url", columnDefinition = "text")
    private String avatarUrl;

    @Column(name = "email_verified", nullable = false)
    private boolean emailVerified;

    @Column(name = "tokens_valid_after", nullable = false)
    private Instant tokensValidAfter;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(schema = "identity", name = "user_roles", joinColumns = @JoinColumn(name = "user_id"))
    @Column(name = "role", nullable = false, columnDefinition = "text")
    @Enumerated(EnumType.STRING)
    private Set<Role> roles = EnumSet.noneOf(Role.class);

    /** Which of the per-role accounts of this email this is; one email holds at most one account of each type. */
    @Column(name = "account_type", nullable = false, updatable = false, columnDefinition = "text")
    @Enumerated(EnumType.STRING)
    private Role accountType;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected User() {
    }

    public User(String email, String passwordHash, String name) {
        this.email = email;
        this.passwordHash = passwordHash;
        this.name = name;
    }

    /** A new account of {@code type}, already holding that role. */
    public User(String email, String passwordHash, String name, Role type) {
        this(email, passwordHash, name);
        addRole(type);
        this.accountType = type;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
        if (tokensValidAfter == null) {
            tokensValidAfter = now;
        }
        if (accountType == null) {
            accountType = roles.contains(Role.ADMIN) ? Role.ADMIN
                    : roles.contains(Role.CUSTOMER) ? Role.CUSTOMER
                    : roles.contains(Role.SELLER) ? Role.SELLER : Role.DEVELOPER;
        }
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public String getEmail() {
        return email;
    }

    /** Only for an address the identity provider has verified (OAuth profile sync). */
    public void changeEmail(String email) {
        this.email = email;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    public boolean hasPassword() {
        return passwordHash != null;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = phone;
    }

    public String getAvatarUrl() {
        return avatarUrl;
    }

    public void setAvatarUrl(String avatarUrl) {
        this.avatarUrl = avatarUrl;
    }

    public boolean isEmailVerified() {
        return emailVerified;
    }

    public void markEmailVerified() {
        this.emailVerified = true;
    }

    public Instant getTokensValidAfter() {
        return tokensValidAfter;
    }

    /** Every access token issued before this instant stops working. */
    public void invalidateTokensIssuedBefore(Instant instant) {
        this.tokensValidAfter = instant;
    }

    public Set<Role> getRoles() {
        return Set.copyOf(roles);
    }

    public boolean hasRole(Role role) {
        return roles.contains(role);
    }

    /**
     * The customer and seller roles each live in an account of their own (linked accounts switch between them), so an
     * account never holds both. DEVELOPER may sit beside either for accounts approved before the split.
     */
    public void addRole(Role role) {
        Role other = role == Role.CUSTOMER ? Role.SELLER : role == Role.SELLER ? Role.CUSTOMER : null;
        if (other != null && (roles.contains(other) || accountType == other)) {
            throw new IllegalStateException("a " + other + " account cannot also hold " + role);
        }
        roles.add(role);
    }

    public Role getAccountType() {
        if (accountType != null) {
            return accountType;
        }
        return roles.contains(Role.ADMIN) ? Role.ADMIN
                : roles.contains(Role.CUSTOMER) ? Role.CUSTOMER
                : roles.contains(Role.SELLER) ? Role.SELLER : Role.DEVELOPER;
    }

    public void removeRole(Role role) {
        roles.remove(role);
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
