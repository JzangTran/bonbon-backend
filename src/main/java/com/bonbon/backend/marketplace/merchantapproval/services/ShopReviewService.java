package com.bonbon.backend.marketplace.merchantapproval.services;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.persistence.SqlFilter;
import com.bonbon.backend.shared.security.CurrentPrincipal;
import com.bonbon.backend.shared.settings.SystemSettingsService;
import com.bonbon.backend.marketplace.merchant.services.ShopApplicationsService;
import com.bonbon.backend.marketplace.merchant.models.VendorStatus;
import com.bonbon.backend.marketplace.merchantapproval.events.ShopReviewed;
import com.bonbon.backend.marketplace.merchantapproval.dto.ReviewDtos;
import com.bonbon.backend.marketplace.merchantapproval.entity.IdentityAccess;
import com.bonbon.backend.marketplace.merchantapproval.entity.ReviewDecision;
import com.bonbon.backend.marketplace.merchantapproval.repository.IdentityAccessRepository;
import com.bonbon.backend.marketplace.merchantapproval.repository.ReviewDecisionRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reviewing shop applications (view-registration-requests.md, approve-seller.md, reject-seller.md) and the
 * delivery radius cap (set-delivery-radius-cap.md). The shop's own state changes through merchant's API.
 */
@Service
public class ShopReviewService {

    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");

    static final String RADIUS_CAP_KEY = "merchant.max_delivery_radius_km";
    private static final Duration IDENTITY_URL_TTL = Duration.ofMinutes(5);

    private final ShopApplicationsService shops;
    private final ReviewDecisionRepository decisions;
    private final IdentityAccessRepository identityAccess;
    private final SystemSettingsService settings;
    private final ApplicationEventPublisher events;

    ShopReviewService(ShopApplicationsService shops, ReviewDecisionRepository decisions, IdentityAccessRepository identityAccess,
            SystemSettingsService settings, ApplicationEventPublisher events) {
        this.shops = shops;
        this.decisions = decisions;
        this.identityAccess = identityAccess;
        this.settings = settings;
        this.events = events;
    }

    /** {@code status}: PENDING (default), REJECTED, APPROVED or ALL submitted applications. */
    @Transactional(readOnly = true)
    public List<ReviewDtos.QueueRow> queue(String status, String query) {
        return queue(status, query, ReviewDtos.QueueFilter.NONE);
    }

    /** The queue narrowed by {@code filter}. It is short (applications waiting for a person), so it is filtered here rather than in SQL. */
    @Transactional(readOnly = true)
    public List<ReviewDtos.QueueRow> queue(String status, String query, ReviewDtos.QueueFilter filter) {
        Set<VendorStatus> statuses = switch (status == null ? "PENDING" : status) {
            case "PENDING" -> EnumSet.of(VendorStatus.PENDING);
            case "REJECTED" -> EnumSet.of(VendorStatus.REJECTED);
            case "APPROVED" -> EnumSet.of(VendorStatus.APPROVED);
            case "ALL" -> EnumSet.of(VendorStatus.PENDING, VendorStatus.REJECTED, VendorStatus.APPROVED, VendorStatus.SUSPENDED);
            default -> throw new BusinessException(HttpStatus.BAD_REQUEST, "STATUS_FILTER_INVALID", "Bộ lọc trạng thái không hợp lệ.");
        };
        String businessType = SqlFilter.oneOf(filter.businessType(), "businessType", "INDIVIDUAL", "HOUSEHOLD");
        boolean newest = "newest".equals(SqlFilter.oneOf(filter.sort(), "sort", "oldest", "newest"));
        if (filter.submittedFrom() != null && filter.submittedTo() != null && filter.submittedTo().isBefore(filter.submittedFrom())) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_RANGE", "Ngày kết thúc phải sau ngày bắt đầu.");
        }
        Instant from = filter.submittedFrom() == null ? null : filter.submittedFrom().atStartOfDay(VIETNAM).toInstant();
        Instant to = filter.submittedTo() == null ? null : filter.submittedTo().plusDays(1).atStartOfDay(VIETNAM).toInstant();
        String province = filter.province() == null || filter.province().isBlank() ? null : fold(filter.province());
        List<ReviewDtos.QueueRow> rows = shops.list(statuses, query).stream()
                .filter(s -> province == null || province.equals(fold(s.province())))
                .filter(s -> businessType == null || businessType.equals(s.businessType()))
                .filter(s -> filter.holderMatches() == null || filter.holderMatches().equals(s.payoutHolderMatchesIdentity()))
                .filter(s -> from == null || s.submittedAt() != null && !s.submittedAt().isBefore(from))
                .filter(s -> to == null || s.submittedAt() != null && s.submittedAt().isBefore(to))
                .map(s -> new ReviewDtos.QueueRow(s,
                        decisions.existsByVendorIdAndDecision(s.vendorId(), ReviewDecision.Decision.REJECTED)))
                .filter(r -> filter.resubmitted() == null || filter.resubmitted() == r.resubmitted())
                .toList();
        return newest ? rows.reversed() : rows;
    }

    /** Lower case without Vietnamese accents or the "Thành phố"/"Tỉnh" prefix, so "Thành phố Hồ Chí Minh" and "ho chi minh" are the same province. */
    private static String fold(String text) {
        if (text == null) {
            return "";
        }
        return Normalizer.normalize(text.strip().toLowerCase(Locale.ROOT).replace('đ', 'd'), Normalizer.Form.NFD).replaceAll("\\p{M}", "").replaceFirst("^(thanh pho|tinh) ", "");
    }

    @Transactional(readOnly = true)
    public ReviewDtos.Application application(UUID vendorId) {
        ShopApplicationsService.Detail detail = shops.detail(vendorId)
                .filter(d -> d.status() != VendorStatus.DRAFT)
                .orElseThrow(ShopReviewService::notFound);
        List<ReviewDtos.Decision> history = decisions.findByVendorIdOrderByDecidedAtDesc(vendorId).stream()
                .map(d -> new ReviewDtos.Decision(d.getDecision().name(), d.getReason(), d.getDecidedById(), d.getDecidedAt()))
                .toList();
        return new ReviewDtos.Application(detail, history);
    }

    /** Every call is logged before the documents are returned. */
    @Transactional
    public ShopApplicationsService.IdentityDocuments identity(CurrentPrincipal admin, UUID vendorId, String ip) {
        shops.detail(vendorId).filter(d -> d.status() != VendorStatus.DRAFT).orElseThrow(ShopReviewService::notFound);
        identityAccess.save(new IdentityAccess(vendorId, admin.id(), ip));
        return shops.identityDocuments(vendorId, IDENTITY_URL_TTL).orElseThrow(ShopReviewService::notFound);
    }

    @Transactional
    public ShopApplicationsService.Decided approve(CurrentPrincipal admin, UUID vendorId) {
        ShopApplicationsService.Decided decided = shops.approve(vendorId);
        decisions.save(new ReviewDecision(vendorId, ReviewDecision.Decision.APPROVED, null, admin.actorType(), admin.id()));
        events.publishEvent(new ShopReviewed(vendorId, decided.ownerUserId(), decided.shopName(), true, null));
        return decided;
    }

    @Transactional
    public ShopApplicationsService.Decided reject(CurrentPrincipal admin, UUID vendorId, String reason) {
        String trimmed = reason.strip();
        ShopApplicationsService.Decided decided = shops.reject(vendorId, trimmed);
        decisions.save(new ReviewDecision(vendorId, ReviewDecision.Decision.REJECTED, trimmed, admin.actorType(), admin.id()));
        events.publishEvent(new ShopReviewed(vendorId, decided.ownerUserId(), decided.shopName(), false, trimmed));
        return decided;
    }

    public ReviewDtos.RadiusCap radiusCap() {
        return new ReviewDtos.RadiusCap(new BigDecimal(settings.getString(RADIUS_CAP_KEY, "3")));
    }

    /** Applies to saves from now on; shops already approved keep their radius until they next edit it. */
    @Transactional
    public ReviewDtos.RadiusCap setRadiusCap(CurrentPrincipal admin, BigDecimal maxRadiusKm) {
        settings.set(RADIUS_CAP_KEY, maxRadiusKm.stripTrailingZeros().toPlainString(), admin.actorType(), admin.id());
        return radiusCap();
    }

    private static BusinessException notFound() {
        return BusinessException.notFound("SHOP_APPLICATION_NOT_FOUND", "Không tìm thấy hồ sơ cửa hàng.");
    }
}
