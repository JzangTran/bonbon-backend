package com.bonbon.backend.marketplace.merchant.services;

import com.bonbon.backend.shared.storage.ObjectStorage;
import com.bonbon.backend.shared.storage.ObjectStorage.Visibility;
import com.bonbon.backend.shared.storage.ValidatedFile;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.security.CurrentPrincipal;
import com.bonbon.backend.marketplace.merchant.events.ShopClosureChanged;
import com.bonbon.backend.marketplace.merchant.models.VendorStatus;
import com.bonbon.backend.marketplace.merchant.dto.ShopApplicationView;
import com.bonbon.backend.marketplace.merchant.dto.ShopProfileRequests;
import com.bonbon.backend.marketplace.merchant.entity.OpeningWindow;
import com.bonbon.backend.marketplace.merchant.entity.Vendor;
import com.bonbon.backend.marketplace.merchant.repository.VendorRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * An approved shop keeping its details current (edit-store-info.md) and switching order intake
 * (pause-orders.md). Fields the administrator once checked (the address) send the shop back to review;
 * the rest apply immediately.
 */
@Service
public class ShopProfileService {

    private final VendorRepository vendors;
    private final ShopAddressRules addressRules;
    private final DeliveryRadiusCap radiusCap;
    private final ShopApplicationService views;
    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;
    private final ObjectStorage storage;
    private final VoucherManagement vouchers;

    ShopProfileService(VendorRepository vendors, ShopAddressRules addressRules, DeliveryRadiusCap radiusCap, ShopApplicationService views, JdbcClient jdbc,
            ApplicationEventPublisher events, ObjectStorage storage, VoucherManagement vouchers) {
        this.vendors = vendors;
        this.addressRules = addressRules;
        this.radiusCap = radiusCap;
        this.views = views;
        this.jdbc = jdbc;
        this.events = events;
        this.storage = storage;
        this.vouchers = vouchers;
    }

    private static final long LOGO_MAX_BYTES = 2L * 1024 * 1024;

    private static final long COVER_MAX_BYTES = 5L * 1024 * 1024;

    /** The picture behind the top of the shop's page; the old file goes once the change is saved. */
    @Transactional
    public ShopApplicationView setCover(CurrentPrincipal owner, MultipartFile upload) {
        Vendor vendor = approvedShop(owner.id());
        ValidatedFile file = ValidatedFile.of(upload, ValidatedFile.IMAGES, COVER_MAX_BYTES);
        String key = storage.put(Visibility.PUBLIC, "shop-cover/" + vendor.getId(), file);
        afterCompletion(rolledBack -> {
            if (rolledBack) {
                deleteQuietly(key);
            }
        });
        String old = vendor.getCoverKey();
        vendor.setCoverKey(key);
        afterCompletion(rolledBack -> {
            if (!rolledBack && old != null) {
                deleteQuietly(old);
            }
        });
        return views.toView(vendors.save(vendor));
    }

    @Transactional
    public ShopApplicationView removeCover(CurrentPrincipal owner) {
        Vendor vendor = approvedShop(owner.id());
        String old = vendor.getCoverKey();
        vendor.setCoverKey(null);
        afterCompletion(rolledBack -> {
            if (!rolledBack && old != null) {
                deleteQuietly(old);
            }
        });
        return views.toView(vendors.save(vendor));
    }

    /** The shop's logo (a square picture next to its name in the app); the old file goes once the change is saved. */
    @Transactional
    public ShopApplicationView setLogo(CurrentPrincipal owner, MultipartFile upload) {
        Vendor vendor = approvedShop(owner.id());
        ValidatedFile file = ValidatedFile.of(upload, ValidatedFile.IMAGES, LOGO_MAX_BYTES);
        String key = storage.put(Visibility.PUBLIC, "shop-logo/" + vendor.getId(), file);
        afterCompletion(rolledBack -> {
            if (rolledBack) {
                deleteQuietly(key);
            }
        });
        String old = vendor.getLogoKey();
        vendor.setLogoKey(key);
        afterCompletion(rolledBack -> {
            if (!rolledBack && old != null) {
                deleteQuietly(old);
            }
        });
        return views.toView(vendors.save(vendor));
    }

    @Transactional
    public ShopApplicationView removeLogo(CurrentPrincipal owner) {
        Vendor vendor = approvedShop(owner.id());
        String old = vendor.getLogoKey();
        vendor.setLogoKey(null);
        afterCompletion(rolledBack -> {
            if (!rolledBack && old != null) {
                deleteQuietly(old);
            }
        });
        return views.toView(vendors.save(vendor));
    }

    private static void afterCompletion(java.util.function.Consumer<Boolean> action) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                action.accept(status == STATUS_ROLLED_BACK);
            }
        });
    }

    private void deleteQuietly(String key) {
        try {
            storage.delete(Visibility.PUBLIC, key);
        } catch (RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger(ShopProfileService.class).warn("Could not delete shop logo {}", key, e);
        }
    }

    @Transactional
    public ShopApplicationView update(CurrentPrincipal owner, ShopProfileRequests.Update req) {
        Vendor vendor = approvedShop(owner.id());
        if (req.name() != null) {
            vendor.setName(req.name().strip());
        }
        if (req.phone() != null) {
            vendor.setPhone(req.phone());
        }
        if (req.email() != null) {
            vendor.setEmail(req.email().strip());
        }
        if (req.website() != null) {
            vendor.setWebsite(req.website().isBlank() ? null : req.website().strip());
        }
        boolean movesPlace = req.provinceCode() != null || req.wardCode() != null || req.lat() != null || req.lng() != null;
        boolean moved = false;
        if (movesPlace) {
            // The form sends the whole address; a field left out keeps its stored value.
            moved = addressRules.apply(vendor,
                    req.provinceCode() != null ? req.provinceCode() : vendor.getProvinceCode(),
                    req.wardCode() != null ? req.wardCode() : vendor.getWardCode(),
                    req.addressDetail() != null ? req.addressDetail() : vendor.getAddressDetail(),
                    req.lat() != null ? req.lat() : vendor.getLat(),
                    req.lng() != null ? req.lng() : vendor.getLng());
            if (moved) {
                vendor.returnToReview(Instant.now());
            }
        } else if (req.addressDetail() != null) {
            vendor.setAddressDetail(req.addressDetail().isBlank() ? null : req.addressDetail().strip());
        }
        if (req.deliveryRadiusKm() != null || req.deliveryFee() != null || req.freeDeliveryThreshold() != null
                || req.minOrderValue() != null || Boolean.TRUE.equals(req.clearFreeDeliveryThreshold())
                || Boolean.TRUE.equals(req.clearMinOrderValue())) {
            // A shop compliant at signup cannot edit its way past a cap lowered since.
            radiusCap.require(vendor, req.deliveryRadiusKm());
            vendor.setShipping(
                    req.deliveryRadiusKm() != null ? req.deliveryRadiusKm() : vendor.getDeliveryRadiusKm(),
                    req.deliveryFee() != null ? req.deliveryFee() : vendor.getDeliveryFee(),
                    Boolean.TRUE.equals(req.clearFreeDeliveryThreshold()) ? null
                            : req.freeDeliveryThreshold() != null ? req.freeDeliveryThreshold() : vendor.getFreeDeliveryThreshold(),
                    Boolean.TRUE.equals(req.clearMinOrderValue()) ? null
                            : req.minOrderValue() != null ? req.minOrderValue() : vendor.getMinOrderValue());
        }
        if (moved) {
            // The new place may be in an area with a lower limit than the radius the shop has.
            radiusCap.require(vendor, vendor.getDeliveryRadiusKm());
        }
        return views.toView(vendors.save(vendor));
    }

    @Transactional
    public ShopApplicationView replaceOpeningHours(CurrentPrincipal owner, ShopProfileRequests.OpeningHours req) {
        Vendor vendor = approvedShop(owner.id());
        List<OpeningWindow> windows = OpeningHoursRules.toWindows(req.openingHours());
        OpeningHoursRules.validate(windows);
        vendor.replaceOpeningHours(windows);
        return views.toView(vendors.save(vendor));
    }

    /** Overrides the schedule at once; orders already accepted are unaffected. */
    @Transactional
    public ShopApplicationView setAcceptingOrders(CurrentPrincipal owner, boolean accepting) {
        return setAcceptingOrders(owner, new ShopProfileRequests.AcceptingOrders(accepting, null, null));
    }

    @Transactional
    public ShopApplicationView setAcceptingOrders(CurrentPrincipal owner, ShopProfileRequests.AcceptingOrders request) {
        boolean accepting = request.accepting();
        Vendor vendor = approvedShop(owner.id());
        if (accepting && vendor.getCommissionStage().pausesOrders()) {
            throw new BusinessException(HttpStatus.CONFLICT, "PAUSED_FOR_COMMISSION",
                    "Quán đang bị tạm ngưng nhận đơn vì chưa trả hoa hồng quá hạn. Trả khoản nợ để nhận đơn trở lại.");
        }
        Instant now = Instant.now();
        Instant until = !accepting && request.pauseMinutes() != null ? now.plus(Duration.ofMinutes(request.pauseMinutes())) : null;
        String reason = request.reason() == null || request.reason().isBlank() ? null : request.reason().strip();
        vendor.setAcceptingOrders(accepting, owner.actorType(), owner.id(), now, until, reason);
        return views.toView(vendors.save(vendor));
    }

    /**
     * The owner closes the shop for good (close-shop.md): from now on it is gone from browsing and takes no new orders, but the orders
     * it has go on. It becomes CLOSED when nothing is left to settle (merchantapproval). Needs a sign-in within the last 10 minutes.
     */
    @Transactional
    public ShopApplicationView requestClose(CurrentPrincipal owner, Instant authTime, ShopProfileRequests.Close request, Instant now) {
        if (authTime == null || authTime.plus(Duration.ofMinutes(10)).isBefore(now)) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "REAUTH_REQUIRED", "Hãy đăng nhập lại trước khi đóng cửa hàng (trong vòng 10 phút).");
        }
        if ("OTHER".equals(request.reason()) && (request.reasonText() == null || request.reasonText().isBlank())) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "REASON_TEXT_REQUIRED", "Lý do khác cần ghi rõ.");
        }
        Vendor vendor = vendors.findByOwnerUserId(owner.id()).orElseThrow(() -> new BusinessException(HttpStatus.CONFLICT, "SHOP_NOT_APPROVED",
                "Bạn chưa có cửa hàng được duyệt.").withProperty("status", "NONE"));
        int changed = vendors.changeStatus(vendor.getId(), VendorStatus.APPROVED, VendorStatus.CLOSING);
        if (changed == 0) {
            changed = vendors.changeStatus(vendor.getId(), VendorStatus.SUSPENDED, VendorStatus.CLOSING);
        }
        if (changed == 0) {
            throw new BusinessException(HttpStatus.CONFLICT, "SHOP_CANNOT_CLOSE", "Chỉ cửa hàng đang hoạt động hoặc đang bị đình chỉ mới đóng được.")
                    .withProperty("status", vendor.getStatus().name());
        }
        jdbc.sql("update vendors set closing_reason = :r, closing_reason_text = :t, closing_requested_at = :at where id = :id")
                .param("r", request.reason()).param("t", request.reasonText() == null || request.reasonText().isBlank() ? null : request.reasonText().strip())
                .param("at", java.sql.Timestamp.from(now)).param("id", vendor.getId()).update();
        vouchers.disableAll(vendor.getId());
        events.publishEvent(new ShopClosureChanged(vendor.getId(), vendor.getOwnerUserId(), vendor.getName(), "CLOSING", request.reason()));
        return views.toView(vendors.findById(vendor.getId()).orElseThrow());
    }

    private Vendor approvedShop(UUID ownerId) {
        Vendor vendor = vendors.findByOwnerUserId(ownerId).orElseThrow(() -> new BusinessException(HttpStatus.CONFLICT,
                "SHOP_NOT_APPROVED", "Bạn chưa có cửa hàng được duyệt.").withProperty("status", "NONE"));
        if (vendor.getStatus() != VendorStatus.APPROVED) {
            throw new BusinessException(HttpStatus.CONFLICT, "SHOP_NOT_APPROVED",
                    "Chỉ cửa hàng đã được duyệt mới sửa được thông tin ở đây.")
                    .withProperty("status", vendor.getStatus().name());
        }
        return vendor;
    }
}
