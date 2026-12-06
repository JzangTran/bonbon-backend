package com.bonbon.backend.marketplace.merchant.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.bonbon.backend.marketplace.merchant.models.VendorStatus;
import com.bonbon.backend.marketplace.merchant.entity.Vendor;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface VendorRepository extends JpaRepository<Vendor, UUID> {

    Optional<Vendor> findByOwnerUserId(UUID ownerUserId);

    /** Moves the shop only if it is still in {@code from}, so two decisions cannot both win. */
    @org.springframework.data.jpa.repository.Modifying(clearAutomatically = true)
    @org.springframework.data.jpa.repository.Query("update Vendor v set v.status = :to where v.id = :id and v.status = :from")
    int changeStatus(@org.springframework.data.repository.query.Param("id") UUID id, @org.springframework.data.repository.query.Param("from") com.bonbon.backend.marketplace.merchant.models.VendorStatus from,
            @org.springframework.data.repository.query.Param("to") com.bonbon.backend.marketplace.merchant.models.VendorStatus to);

    /** {@code pattern} is a lower-case LIKE pattern ({@code %} matches everything). */
    @Query("""
            select v from Vendor v
            where v.status in :statuses
              and (lower(coalesce(v.name, '')) like :pattern or lower(coalesce(v.ward, '')) like :pattern
                   or lower(coalesce(v.province, '')) like :pattern)
            order by v.submittedAt asc nulls last""")
    List<Vendor> search(@Param("statuses") Collection<VendorStatus> statuses, @Param("pattern") String pattern);
}
