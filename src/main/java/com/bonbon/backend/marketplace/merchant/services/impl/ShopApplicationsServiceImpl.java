package com.bonbon.backend.marketplace.merchant.services.impl;

import com.bonbon.backend.marketplace.merchant.*;
import com.bonbon.backend.marketplace.merchant.services.*;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.bonbon.backend.shared.crypto.FieldCipher;
import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.storage.ObjectStorage;
import com.bonbon.backend.marketplace.merchant.services.ShopApplicationsService;
import com.bonbon.backend.marketplace.merchant.VendorStatus;
import com.bonbon.backend.marketplace.merchant.entity.PayoutAccount;
import com.bonbon.backend.marketplace.merchant.entity.Vendor;
import com.bonbon.backend.marketplace.merchant.entity.VendorIdentity;
import com.bonbon.backend.marketplace.merchant.entity.VendorTaxInfo;
import com.bonbon.backend.marketplace.merchant.repository.PayoutAccountRepository;
import com.bonbon.backend.marketplace.merchant.repository.VendorIdentityRepository;
import com.bonbon.backend.marketplace.merchant.repository.VendorRepository;
import com.bonbon.backend.marketplace.merchant.repository.VendorTaxInfoRepository;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The merchant side of shop review: reading applications and applying the decision to the shop. */
@Service
class ShopApplicationsServiceImpl implements ShopApplicationsService {

    private static final Duration LICENCE_URL_TTL = Duration.ofMinutes(5);

    private final VendorRepository vendors;
    private final VendorTaxInfoRepository taxInfos;
    private final VendorIdentityRepository identities;
    private final PayoutAccountRepository payouts;
    private final ObjectStorage storage;
    private final FieldCipher cipher;
    private final JdbcClient jdbc;

    ShopApplicationsServiceImpl(VendorRepository vendors, VendorTaxInfoRepository taxInfos, VendorIdentityRepository identities,
            PayoutAccountRepository payouts, ObjectStorage storage, FieldCipher cipher, JdbcClient jdbc) {
        this.vendors = vendors;
        this.taxInfos = taxInfos;
        this.identities = identities;
        this.payouts = payouts;
        this.storage = storage;
        this.cipher = cipher;
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Duplicate> duplicatesOf(UUID vendorId) {
        List<Duplicate> found = new java.util.ArrayList<>(jdbc.sql("""
                select v.id, v.name, v.status from vendor_tax_info t join vendor_tax_info o on o.tax_code = t.tax_code and o.vendor_id <> t.vendor_id
                join vendors v on v.id = o.vendor_id where t.vendor_id = :id and t.tax_code is not null and t.tax_code <> '' and v.status <> 'DRAFT'""")
                .param("id", vendorId)
                .query((rs, n) -> new Duplicate(rs.getObject("id", UUID.class), rs.getString("name"), VendorStatus.valueOf(rs.getString("status")), "TAX_CODE")).list());
        jdbc.sql("""
                select v.id, v.name, v.status from vendor_identity i join vendor_identity o on o.doc_number_last4 = i.doc_number_last4
                       and lower(o.full_name) = lower(i.full_name) and o.vendor_id <> i.vendor_id
                join vendors v on v.id = o.vendor_id where i.vendor_id = :id and i.doc_number_last4 is not null and i.full_name is not null and v.status <> 'DRAFT'""")
                .param("id", vendorId)
                .query((rs, n) -> new Duplicate(rs.getObject("id", UUID.class), rs.getString("name"), VendorStatus.valueOf(rs.getString("status")), "POSSIBLE_SAME_PERSON"))
                .list().stream().filter(d -> found.stream().noneMatch(f -> f.vendorId().equals(d.vendorId()))).forEach(found::add);
        return found;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Summary> list(Set<VendorStatus> statuses, String query) {
        String pattern = "%" + (query == null ? "" : query.strip().toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")) + "%";
        return vendors.search(statuses, pattern).stream().map(v -> {
            VendorTaxInfo tax = taxInfos.findById(v.getId()).orElse(null);
            return new Summary(v.getId(), v.getOwnerUserId(), v.getName(), v.getWard(), v.getProvince(),
                    tax == null || tax.getBusinessType() == null ? null : tax.getBusinessType().name(), v.getStatus(),
                    v.getSubmittedAt(), holderMatches(v.getId()));
        }).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Detail> detail(UUID vendorId) {
        return vendors.findById(vendorId).map(v -> {
            VendorTaxInfo tax = taxInfos.findById(v.getId()).orElse(null);
            PayoutAccount payout = payouts.findActive(v.getId()).orElse(null);
            VendorIdentity id = identities.findById(v.getId()).orElse(null);
            return new Detail(v.getId(), v.getOwnerUserId(), v.getStatus(), v.getRejectionReason(), v.getSubmittedAt(),
                    v.getDecidedAt(), v.getName(), v.getPhone(), v.getEmail(), v.getFormattedAddress(), v.getAddressDetail(),
                    v.getWard(), v.getProvince(), v.getLat(), v.getLng(),
                    v.getOpeningHours().stream().map(w -> new Hours(w.weekday(), w.opensAt(), w.closesAt())).toList(),
                    v.getDeliveryRadiusKm(), v.getDeliveryFee(), v.getFreeDeliveryThreshold(), v.getMinOrderValue(),
                    tax == null || tax.getBusinessType() == null ? null : tax.getBusinessType().name(),
                    tax == null ? null : tax.getBusinessName(), tax == null ? null : tax.getBusinessAddress(),
                    tax == null ? null : tax.getTaxCode(), tax == null ? List.of() : tax.getInvoiceEmails(),
                    tax == null || tax.getLicenseFileKey() == null ? null : storage.signedUrl(tax.getLicenseFileKey(), LICENCE_URL_TTL),
                    payout == null ? null : payout.getBankName(), payout == null ? null : payout.getAccountLast4(),
                    payout == null ? null : payout.getAccountHolderName(),
                    PersonNames.sameName(payout == null ? null : payout.getAccountHolderName(), id == null ? null : id.getFullName()),
                    id == null || id.getDocType() == null ? null : id.getDocType().name(), id == null ? null : id.getFullName());
        });
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<IdentityDocuments> identityDocuments(UUID vendorId, Duration urlTtl) {
        return identities.findById(vendorId).map(id -> new IdentityDocuments(
                id.getDocType() == null ? null : id.getDocType().name(),
                id.getDocNumberEncrypted() == null ? null : cipher.decrypt(id.getDocNumberEncrypted()),
                id.getFullName(),
                id.getFrontFileKey() == null ? null : storage.signedUrl(id.getFrontFileKey(), urlTtl),
                id.getSelfieFileKey() == null ? null : storage.signedUrl(id.getSelfieFileKey(), urlTtl)));
    }

    @Override
    @Transactional
    public Decided approve(UUID vendorId) {
        Vendor vendor = pending(vendorId);
        vendor.approve(Instant.now());
        return decided(vendors.save(vendor));
    }

    @Override
    @Transactional
    public Decided reject(UUID vendorId, String reason) {
        Vendor vendor = pending(vendorId);
        vendor.reject(reason, Instant.now());
        return decided(vendors.save(vendor));
    }

    @Override
    @Transactional
    public Decided suspend(UUID vendorId) {
        return move(vendorId, VendorStatus.APPROVED, VendorStatus.SUSPENDED, "SHOP_NOT_APPROVED", "Cửa hàng này không ở trạng thái đang hoạt động.");
    }

    @Override
    @Transactional
    public Decided finishClosing(UUID vendorId) {
        Decided decided = move(vendorId, VendorStatus.CLOSING, VendorStatus.CLOSED, "SHOP_NOT_CLOSING", "Cửa hàng này không đang trong quá trình đóng.");
        jdbc.sql("update vendors set closed_at = now() where id = :id").param("id", vendorId).update();
        return decided;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Closing> closing() {
        return jdbc.sql("select id, owner_user_id, name, closing_reason, closing_reason_text, closing_requested_at from vendors where status = 'CLOSING' order by closing_requested_at, id")
                .query((rs, n) -> new Closing(rs.getObject("id", UUID.class), rs.getObject("owner_user_id", UUID.class), rs.getString("name"), rs.getString("closing_reason"),
                        rs.getString("closing_reason_text"), rs.getTimestamp("closing_requested_at") == null ? null : rs.getTimestamp("closing_requested_at").toInstant()))
                .list();
    }

    @Override
    @Transactional
    public Decided reinstate(UUID vendorId) {
        return move(vendorId, VendorStatus.SUSPENDED, VendorStatus.APPROVED, "SHOP_NOT_SUSPENDED", "Cửa hàng này không bị đình chỉ.");
    }

    /** A conditional update, so two administrators (or the job and an administrator) cannot both move the same shop. */
    private Decided move(UUID vendorId, VendorStatus from, VendorStatus to, String code, String message) {
        Vendor vendor = vendors.findById(vendorId).orElseThrow(() -> BusinessException.notFound("SHOP_NOT_FOUND", "Không tìm thấy cửa hàng."));
        int changed = vendors.changeStatus(vendorId, from, to);
        if (changed == 0) {
            throw new BusinessException(HttpStatus.CONFLICT, code, message).withProperty("status", vendor.getStatus().name());
        }
        return new Decided(vendor.getId(), vendor.getOwnerUserId(), vendor.getName(), to);
    }

    private Vendor pending(UUID vendorId) {
        Vendor vendor = vendors.findById(vendorId).orElseThrow(() -> BusinessException.notFound("SHOP_NOT_FOUND",
                "Không tìm thấy cửa hàng."));
        if (vendor.getStatus() != VendorStatus.PENDING) {
            throw new BusinessException(HttpStatus.CONFLICT, "SHOP_NOT_PENDING", "Hồ sơ này không ở trạng thái chờ duyệt.")
                    .withProperty("status", vendor.getStatus().name());
        }
        return vendor;
    }

    private Boolean holderMatches(UUID vendorId) {
        String holder = payouts.findActive(vendorId).map(PayoutAccount::getAccountHolderName).orElse(null);
        String owner = identities.findById(vendorId).map(VendorIdentity::getFullName).orElse(null);
        return PersonNames.sameName(holder, owner);
    }

    private static Decided decided(Vendor v) {
        return new Decided(v.getId(), v.getOwnerUserId(), v.getName(), v.getStatus());
    }
}
