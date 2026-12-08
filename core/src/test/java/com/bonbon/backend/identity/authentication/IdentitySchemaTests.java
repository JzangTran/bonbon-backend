package com.bonbon.backend.identity.authentication;

import com.bonbon.backend.identity.authentication.models.Permission;
import com.bonbon.backend.identity.authentication.models.Role;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.bonbon.backend.TestcontainersConfiguration;
import com.bonbon.backend.identity.authentication.entity.User;
import com.bonbon.backend.identity.authentication.repository.RolePermissionRepository;
import com.bonbon.backend.identity.authentication.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
class IdentitySchemaTests {

    @Autowired
    UserRepository users;

    @Autowired
    RolePermissionRepository rolePermissions;

    @Autowired
    JdbcClient jdbc;

    @Test
    void oneEmailHoldsASeparateAccountPerRole() {
        users.saveAndFlush(new User("lan@example.com", "hash-customer", "Lan", Role.CUSTOMER));
        users.saveAndFlush(new User("LAN@example.com", "hash-seller", "Lan", Role.SELLER));

        assertThat(users.findAllByEmail("LAN@Example.com")).extracting(User::getAccountType)
                .containsExactly(Role.CUSTOMER, Role.SELLER);
        User seller = users.findByEmailAndType("lan@example.com", Role.SELLER).orElseThrow();
        assertThat(seller.getRoles()).containsExactly(Role.SELLER);
        assertThat(seller.getPasswordHash()).isEqualTo("hash-seller");
        assertThat(seller.isEmailVerified()).isFalse();
        assertThat(seller.getTokensValidAfter()).isNotNull();
    }

    @Test
    void anAccountNeverHoldsBothCustomerAndSeller() {
        User user = new User("mai@example.com", "hash", "Mai", Role.CUSTOMER);
        assertThatThrownBy(() -> user.addRole(Role.SELLER)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void emailIsUniquePerAccountTypeIgnoringCase() {
        users.saveAndFlush(new User("minh@example.com", "hash", "Minh", Role.CUSTOMER));
        assertThatThrownBy(() -> users.saveAndFlush(new User("MINH@example.com", "hash", "Minh 2", Role.CUSTOMER)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void adminCannotHoldAnotherRole() {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO users (id, email, name, account_type) VALUES (:id, 'admin@example.com', 'Admin', 'ADMIN')")
                .param("id", id).update();
        jdbc.sql("INSERT INTO user_roles (user_id, role) VALUES (:id, 'ADMIN')").param("id", id).update();

        assertThatThrownBy(() -> jdbc.sql("INSERT INTO user_roles (user_id, role) VALUES (:id, 'SELLER')")
                .param("id", id).update())
                .hasMessageContaining("admin identity cannot hold other roles");
    }

    @Test
    void sellerCannotBecomeAdmin() {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO users (id, email, name, account_type) VALUES (:id, 'shop@example.com', 'Shop', 'SELLER')")
                .param("id", id).update();
        jdbc.sql("INSERT INTO user_roles (user_id, role) VALUES (:id, 'SELLER')").param("id", id).update();

        assertThatThrownBy(() -> jdbc.sql("INSERT INTO user_roles (user_id, role) VALUES (:id, 'ADMIN')")
                .param("id", id).update())
                .hasMessageContaining("admin identity cannot hold other roles");
    }

    @Test
    void seededPermissionsAreExactlyTheCatalog() {
        Set<String> seeded = Set.copyOf(rolePermissions.findAllPermissionCodes());
        Set<String> catalog = Arrays.stream(Permission.values()).map(Permission::code).collect(Collectors.toSet());
        assertThat(seeded).isEqualTo(catalog);
    }

    @Test
    void customerGetsOnlyCustomerPermissions() {
        List<String> perms = rolePermissions.findPermissionCodes("CUSTOMER");
        assertThat(perms).containsExactlyInAnyOrder(
                "order:create", "order:cancel", "order:report", "review:create", "conversation:read", "conversation:write");
    }
}
