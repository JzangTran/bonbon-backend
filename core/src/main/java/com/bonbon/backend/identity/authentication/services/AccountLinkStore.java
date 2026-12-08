package com.bonbon.backend.identity.authentication.services;

import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.bonbon.backend.identity.authentication.services.AccountLinks;
import com.bonbon.backend.identity.authentication.models.Role;
import com.bonbon.backend.identity.authentication.dto.UserSummary;
import com.bonbon.backend.identity.authentication.entity.User;
import com.bonbon.backend.identity.authentication.repository.UserRepository;
import com.bonbon.backend.shared.exception.BusinessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The links between a customer account and a seller account (identity.account_links); the proofs live in AccountLinkService. */
@Component
class AccountLinkStore implements AccountLinks {

    private final JdbcClient jdbc;
    private final UserRepository users;

    AccountLinkStore(JdbcClient jdbc, UserRepository users) {
        this.jdbc = jdbc;
        this.users = users;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> linkedAccount(UUID userId) {
        return jdbc.sql("""
                select case when customer_user_id = :u then seller_user_id else customer_user_id end
                from identity.account_links where customer_user_id = :u or seller_user_id = :u""")
                .param("u", userId).query(UUID.class).optional();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean samePerson(UUID a, UUID b) {
        if (a.equals(b) || linkedAccount(a).filter(b::equals).isPresent()) {
            return true;
        }
        return jdbc.sql("""
                select count(*) from identity.users x join identity.users y on lower(x.email) = lower(y.email)
                where x.id = :a and y.id = :b""").param("a", a).param("b", b).query(Long.class).single() > 0;
    }

    Optional<User> linkedUser(UUID userId) {
        return linkedAccount(userId).flatMap(users::findById);
    }

    /** Who is signed in; {@code availableRoles} holds the active role and, when linked, the role of the other account. */
    UserSummary summary(User user, Role active) {
        Set<Role> available = EnumSet.of(active);
        if (active == Role.CUSTOMER || active == Role.SELLER) {
            linkedUser(user.getId()).ifPresent(other -> available.add(other.getAccountType()));
        }
        return UserSummary.of(user, active, available);
    }

    void insert(User a, User b) {
        User customer = a.getAccountType() == Role.CUSTOMER ? a : b;
        User seller = a.getAccountType() == Role.SELLER ? a : b;
        if (customer.getAccountType() != Role.CUSTOMER || seller.getAccountType() != Role.SELLER) {
            throw new BusinessException(HttpStatus.CONFLICT, "INVALID_LINK", "Chỉ liên kết được một tài khoản khách hàng với một tài khoản bán hàng.");
        }
        try {
            jdbc.sql("insert into identity.account_links (customer_user_id, seller_user_id) values (:c, :s)")
                    .param("c", customer.getId()).param("s", seller.getId()).update();
        } catch (DuplicateKeyException e) {
            throw new BusinessException(HttpStatus.CONFLICT, "ALREADY_LINKED", "Một trong hai tài khoản đã được liên kết.");
        }
    }

    void delete(UUID userId) {
        jdbc.sql("delete from identity.account_links where customer_user_id = :u or seller_user_id = :u").param("u", userId).update();
    }
}
