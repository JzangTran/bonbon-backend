package com.bonbon.backend.identity.authentication.repository;

import java.util.Optional;
import java.util.UUID;

import com.bonbon.backend.identity.authentication.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<User, UUID> {

    @Query("select u from User u where lower(u.email) = lower(:email) and u.accountType = :type")
    Optional<User> findByEmailAndType(@Param("email") String email, @Param("type") com.bonbon.backend.identity.authentication.models.Role type);

    /** Every account of this email, one per type. */
    @Query("select u from User u where lower(u.email) = lower(:email) order by u.createdAt")
    java.util.List<User> findAllByEmail(@Param("email") String email);

    @Query("select count(u) > 0 from User u join u.roles r where r = :role")
    boolean existsWithRole(@Param("role") com.bonbon.backend.identity.authentication.models.Role role);
}
