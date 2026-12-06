package com.bonbon.backend.marketplace.merchant.services;

import com.bonbon.backend.marketplace.merchant.services.*;
import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.security.CurrentPrincipal;
import com.bonbon.backend.marketplace.merchant.services.VoucherService;
import com.bonbon.backend.marketplace.merchant.VendorStatus;
import com.bonbon.backend.marketplace.merchant.dto.VoucherViews;
import com.bonbon.backend.marketplace.merchant.entity.Vendor;
import com.bonbon.backend.marketplace.merchant.entity.Voucher;
import com.bonbon.backend.marketplace.merchant.repository.VendorRepository;
import com.bonbon.backend.marketplace.merchant.repository.VoucherRepository;

import com.bonbon.backend.marketplace.merchant.*;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * What the order module needs from a shop's vouchers (manage-vouchers.md, place-order.md). The shop funds a voucher: it comes off
 * the food value, so commission is charged on what is left. A use is reserved atomically with the order and released when the
 * order ends cancelled or rejected.
 */
public interface VoucherService {

    /** The shop's vouchers a customer can use now, soonest ending first; empty for a shop that is not approved. */
    List<Offer> offers(UUID vendorId);

    /** The shops with a voucher a customer can use now: what the home page's "Khuyến mãi" counts besides discounted dishes. */
    Set<UUID> shopsWithOffers();

    /** Works out the discount on this food value, or says why the voucher does not apply. Nothing is reserved yet. */
    Quote quote(UUID vendorId, String code, int itemsTotal);

    /** Takes one use, atomically: false when the last use has just gone. */
    boolean reserve(UUID voucherId);

    /** Gives a use back (the order ended cancelled or rejected). */
    void release(UUID voucherId);

    /** The code a voucher had, for showing on an order. */
    Optional<String> codeOf(UUID voucherId);

    record Offer(UUID id, String code, String discountType, int discountValue, Integer maxDiscount, Integer minOrderValue,
            Instant validFrom, Instant validTo, Integer maxPerCustomer) {
    }

    record Quote(UUID voucherId, int discount, Integer maxPerCustomer) {
    }

    List<VoucherViews.Item> list(CurrentPrincipal owner);

    VoucherViews.Item create(CurrentPrincipal owner, VoucherViews.Create req);

    VoucherViews.Item update(CurrentPrincipal owner, UUID id, VoucherViews.Update req);

    VoucherViews.Item setStatus(CurrentPrincipal owner, UUID id, String status);

    void disableAll(UUID vendorId);
}
