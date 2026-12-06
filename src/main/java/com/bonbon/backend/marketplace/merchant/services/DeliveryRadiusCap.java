package com.bonbon.backend.marketplace.merchant.services;

import java.math.BigDecimal;

import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.settings.SystemSettingsService;
import com.bonbon.backend.marketplace.merchant.entity.Vendor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * The largest delivery radius a shop may set, checked whenever it saves its radius: in the wizard, at submission, and when an
 * approved shop edits it. One platform-wide limit (set-delivery-radius-cap.md) applies to every shop.
 */
@Component
class DeliveryRadiusCap {

    static final String KEY = "merchant.max_delivery_radius_km";

    private final SystemSettingsService settings;

    DeliveryRadiusCap(SystemSettingsService settings) {
        this.settings = settings;
    }

    /** The platform-wide limit. */
    BigDecimal maxKm() {
        return new BigDecimal(settings.getString(KEY, "3"));
    }

    /** The limit that applies to this shop, the platform-wide one. */
    BigDecimal maxKm(Vendor vendor) {
        return maxKm();
    }

    void require(Vendor vendor, BigDecimal radiusKm) {
        BigDecimal cap = maxKm(vendor);
        if (radiusKm != null && radiusKm.compareTo(cap) > 0) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "DELIVERY_RADIUS_TOO_LARGE",
                    "Bán kính giao hàng tối đa là " + cap.stripTrailingZeros().toPlainString() + " km.")
                    .withProperty("maxDeliveryRadiusKm", cap);
        }
    }
}
