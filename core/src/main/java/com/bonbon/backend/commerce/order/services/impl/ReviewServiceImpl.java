package com.bonbon.backend.commerce.order.services.impl;

import com.bonbon.backend.commerce.order.services.*;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.ratelimit.RateLimiter;
import com.bonbon.backend.shared.storage.ObjectStorage;
import com.bonbon.backend.shared.storage.ObjectStorage.Visibility;
import com.bonbon.backend.shared.storage.ValidatedFile;
import com.bonbon.backend.commerce.order.entity.ReviewPhoto;
import com.bonbon.backend.commerce.order.repository.ReviewPhotoRepository;
import com.bonbon.backend.shared.persistence.ActorType;
import com.bonbon.backend.shared.settings.SystemSettingsService;
import com.bonbon.backend.marketplace.merchant.services.ShopOrderingService;
import com.bonbon.backend.marketplace.merchant.services.ShopRatingService;
import com.bonbon.backend.commerce.order.models.OrderStatus;
import com.bonbon.backend.commerce.order.models.ReviewViews;
import com.bonbon.backend.commerce.order.services.ReviewService;
import com.bonbon.backend.commerce.order.entity.Order;
import com.bonbon.backend.commerce.order.entity.Review;
import com.bonbon.backend.commerce.order.entity.ReviewResponse;
import com.bonbon.backend.commerce.order.repository.OrderRepository;
import com.bonbon.backend.commerce.order.repository.ReviewRepository;
import com.bonbon.backend.commerce.order.repository.ReviewResponseRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reviews of delivered orders (review-order.md), the shop's reply (respond-to-review.md) and what the public sees.
 * A customer's review and a shop's reply share one edit window, so neither side needs a separate justification.
 */
@Service
public class ReviewServiceImpl implements ReviewService {

    static final String EDIT_WINDOW_KEY = "review.edit_window_hours";
    private static final int MAX_PAGE_SIZE = 100;
    private static final int PHOTO_UPLOADS_PER_HOUR = 30;
    private static final long PHOTO_MAX_BYTES = 5L * 1024 * 1024;

    private final ReviewRepository reviews;
    private final ReviewResponseRepository responses;
    private final OrderRepository orders;
    private final ShopOrderingService shops;
    private final ShopRatingService ratings;
    private final SystemSettingsService settings;
    private final JdbcClient jdbc;
    private final ReviewPhotoRepository photos;
    private final ObjectStorage storage;
    private final RateLimiter limiter;

    ReviewServiceImpl(ReviewRepository reviews, ReviewResponseRepository responses, OrderRepository orders, ShopOrderingService shops,
            ShopRatingService ratings, SystemSettingsService settings, JdbcClient jdbc, ReviewPhotoRepository photos, ObjectStorage storage,
            RateLimiter limiter) {
        this.photos = photos;
        this.storage = storage;
        this.limiter = limiter;
        this.reviews = reviews;
        this.responses = responses;
        this.orders = orders;
        this.shops = shops;
        this.ratings = ratings;
        this.settings = settings;
        this.jdbc = jdbc;
    }

    // --- the customer

    @Transactional
    @Override
    public ReviewViews.Review post(UUID customerId, UUID orderId, int rating, String comment, List<String> photoKeys) {
        Order order = orders.findByIdAndCustomerId(orderId, customerId)
                .orElseThrow(() -> BusinessException.notFound("ORDER_NOT_FOUND", "Không tìm thấy đơn hàng."));
        if (order.getStatus() != OrderStatus.DELIVERED) {
            throw BusinessException.conflict("REVIEW_NOT_ALLOWED", "Chỉ đánh giá được đơn đã giao.");
        }
        if (reviews.existsByOrderId(orderId)) {
            throw BusinessException.conflict("ALREADY_REVIEWED", "Bạn đã đánh giá đơn này rồi.");
        }
        Review review = new Review(orderId, order.getVendorId(), customerId, rating, clean(comment),
                ReviewerNames.shorten(order.getDeliveryName()), Instant.now());
        try {
            reviews.saveAndFlush(review);
        } catch (DataIntegrityViolationException e) {
            throw BusinessException.conflict("ALREADY_REVIEWED", "Bạn đã đánh giá đơn này rồi.");
        }
        savePhotos(customerId, review.getId(), photoKeys);
        refreshRating(order.getVendorId());
        return customerView(review, order.getNumber(), null);
    }

    @Transactional(readOnly = true)
    @Override
    public ReviewViews.Review mine(UUID customerId, UUID orderId) {
        Order order = ownOrder(customerId, orderId);
        Review review = reviews.findByOrderId(orderId)
                .orElseThrow(() -> BusinessException.notFound("REVIEW_NOT_FOUND", "Đơn này chưa có đánh giá."));
        return customerView(review, order.getNumber(), responses.findByReviewId(review.getId()).orElse(null));
    }

    @Transactional
    @Override
    public ReviewViews.Review edit(UUID customerId, UUID orderId, int rating, String comment, List<String> photoKeys) {
        Order order = ownOrder(customerId, orderId);
        Review review = editable(orderId);
        review.edit(rating, clean(comment), Instant.now());
        reviews.saveAndFlush(review);
        if (photoKeys != null) {
            photos.deleteByReview(review.getId());
            photos.flush();
            savePhotos(customerId, review.getId(), photoKeys);
        }
        refreshRating(review.getVendorId());
        return customerView(review, order.getNumber(), responses.findByReviewId(review.getId()).orElse(null));
    }

    @Transactional
    @Override
    public void delete(UUID customerId, UUID orderId) {
        ownOrder(customerId, orderId);
        Review review = editable(orderId);
        reviews.delete(review);
        reviews.flush();
        refreshRating(review.getVendorId());
    }

    // --- the public

    @Transactional(readOnly = true)
    @Override
    public ReviewViews.Page forShop(UUID vendorId, boolean topRated, boolean withPhotosOnly, int page, int size) {
        checkPage(page, size);
        shops.shop(vendorId).orElseThrow(() -> BusinessException.notFound("VENDOR_NOT_FOUND", "Không tìm thấy quán."));
        Sort order = topRated ? Sort.by(Sort.Order.desc("rating"), Sort.Order.desc("createdAt"), Sort.Order.desc("id")) : newestFirst();
        Page<Review> found = reviews.findVisibleByVendor(vendorId, withPhotosOnly, PageRequest.of(page, size, order));
        Map<UUID, ReviewResponse> replies = repliesOf(found.getContent());
        Map<UUID, Integer> reviewerCounts = reviewerCounts(found.getContent().stream().map(Review::getCustomerId).distinct().toList());
        Map<UUID, List<String>> pictures = photoUrls(found.getContent().stream().map(Review::getId).toList());
        List<ReviewViews.Review> items = found.getContent().stream()
                .map(r -> publicView(r, replies.get(r.getId()), pictures.get(r.getId()),
                        reviewerCounts.getOrDefault(r.getCustomerId(), 1))).toList();
        ShopRatingService.RatingTotals totals = totals(vendorId);
        Double average = totals.count() == 0 ? null : Math.round(totals.sum() * 10.0 / totals.count()) / 10.0;
        return new ReviewViews.Page(items, page, size, found.getTotalElements(), average, totals.count(), breakdown(vendorId));
    }

    @Override
    public ReviewViews.PhotoUpload uploadPhoto(UUID customerId, org.springframework.web.multipart.MultipartFile file) {
        if (!limiter.tryAcquire("review-photo:" + customerId, PHOTO_UPLOADS_PER_HOUR, java.time.Duration.ofHours(1))) {
            throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_UPLOADS", "Tải ảnh quá nhiều lần, hãy thử lại sau.");
        }
        String key = storage.put(Visibility.PUBLIC, photoPrefix(customerId), ValidatedFile.of(file, ValidatedFile.IMAGES, PHOTO_MAX_BYTES));
        return new ReviewViews.PhotoUpload(key, storage.publicUrl(key));
    }

    private static String photoPrefix(UUID customerId) {
        return "review/" + customerId;
    }

    /** Keeps the photos in order; a key must be one this customer uploaded. */
    private void savePhotos(UUID customerId, UUID reviewId, List<String> keys) {
        if (keys == null || keys.isEmpty()) {
            return;
        }
        String prefix = photoPrefix(customerId) + "/";
        List<String> distinct = keys.stream().map(String::strip).distinct().toList();
        if (distinct.size() > 5 || distinct.stream().anyMatch(k -> !k.startsWith(prefix) || k.contains(".."))) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_PHOTO", "Ảnh không hợp lệ, hãy tải ảnh lên lại.");
        }
        for (int i = 0; i < distinct.size(); i++) {
            photos.save(new ReviewPhoto(reviewId, i, distinct.get(i)));
        }
        photos.flush();
    }

    private List<String> photoKeys(UUID reviewId) {
        List<String> keys = photos.findByReviewIdInOrderByReviewIdAscPositionAsc(List.of(reviewId)).stream().map(ReviewPhoto::getPhotoKey).toList();
        return keys.isEmpty() ? null : keys;
    }

    private List<String> photoUrls(UUID reviewId) {
        // none: left out of the JSON, like the other fields that do not apply
        return photoUrls(List.of(reviewId)).get(reviewId);
    }

    private Map<UUID, List<String>> photoUrls(List<UUID> reviewIds) {
        if (reviewIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, List<String>> urls = new java.util.HashMap<>();
        for (ReviewPhoto p : photos.findByReviewIdInOrderByReviewIdAscPositionAsc(reviewIds)) {
            urls.computeIfAbsent(p.getReviewId(), k -> new java.util.ArrayList<>()).add(storage.publicUrl(p.getPhotoKey()));
        }
        return urls;
    }

    /** Visible reviews by each of these customers, at any shop. */
    private Map<UUID, Integer> reviewerCounts(List<UUID> customers) {
        if (customers.isEmpty()) {
            return Map.of();
        }
        Map<UUID, Integer> counts = new java.util.HashMap<>();
        jdbc.sql("select customer_id, count(*)::int from reviews where customer_id in (:ids) and hidden_at is null group by customer_id")
                .param("ids", customers).query((rs, n) -> counts.put(rs.getObject(1, UUID.class), rs.getInt(2))).list();
        return counts;
    }

    /** Visible reviews per star, five stars first. */
    private List<Integer> breakdown(UUID vendorId) {
        int[] counts = new int[5];
        jdbc.sql("select rating, count(*)::int from reviews where vendor_id = :v and hidden_at is null group by rating").param("v", vendorId)
                .query((rs, n) -> counts[5 - rs.getInt(1)] = rs.getInt(2)).list();
        return java.util.Arrays.stream(counts).boxed().toList();
    }

    // --- the shop

    @Override
    @Transactional(readOnly = true)
    public ReviewViews.Page list(UUID vendorId, boolean unrepliedOnly, int page, int size) {
        checkPage(page, size);
        Page<Review> found = reviews.findForShop(vendorId, !unrepliedOnly, PageRequest.of(page, size, newestFirst()));
        Map<UUID, ReviewResponse> replies = repliesOf(found.getContent());
        Map<UUID, Long> numbers = numbers(found.getContent().stream().map(Review::getOrderId).toList());
        List<ReviewViews.Review> items = found.getContent().stream()
                .map(r -> shopView(r, numbers.get(r.getOrderId()), replies.get(r.getId()))).toList();
        return new ReviewViews.Page(items, page, size, found.getTotalElements(), null, null, null);
    }

    @Override
    @Transactional
    public ReviewViews.Review respond(UUID vendorId, UUID reviewId, String text, ActorType by, UUID actorId) {
        Review review = ownReview(vendorId, reviewId);
        if (responses.findByReviewId(reviewId).isPresent()) {
            throw BusinessException.conflict("ALREADY_RESPONDED", "Đánh giá này đã có phản hồi.");
        }
        try {
            responses.saveAndFlush(new ReviewResponse(reviewId, text.strip(), by, actorId, Instant.now()));
        } catch (DataIntegrityViolationException e) {
            throw BusinessException.conflict("ALREADY_RESPONDED", "Đánh giá này đã có phản hồi.");
        }
        return shopView(review, number(review), responses.findByReviewId(reviewId).orElseThrow());
    }

    @Override
    @Transactional
    public ReviewViews.Review editResponse(UUID vendorId, UUID reviewId, String text, ActorType by, UUID actorId) {
        Review review = ownReview(vendorId, reviewId);
        ReviewResponse reply = editableResponse(reviewId);
        reply.edit(text.strip(), by, actorId, Instant.now());
        responses.saveAndFlush(reply);
        return shopView(review, number(review), reply);
    }

    @Override
    @Transactional
    public void deleteResponse(UUID vendorId, UUID reviewId) {
        ownReview(vendorId, reviewId);
        responses.delete(editableResponse(reviewId));
    }

    // --- shared with moderation

    /** Brings the shop's stored average in step with the visible reviews; call it in the transaction that changed one. */
    @Override
    public void refreshRating(UUID vendorId) {
        reviews.flush();
        ratings.refresh(vendorId, () -> totals(vendorId));
    }

    Duration editWindow() {
        return Duration.ofHours(settings.getLong(EDIT_WINDOW_KEY, 24));
    }

    @Override
    public Map<UUID, Long> numbers(Collection<UUID> orderIds) {
        Map<UUID, Long> result = new HashMap<>();
        orders.findAllById(orderIds).forEach(o -> result.put(o.getId(), o.getNumber()));
        return result;
    }

    @Override
    public Map<UUID, ReviewResponse> repliesOf(Collection<Review> list) {
        if (list.isEmpty()) {
            return Map.of();
        }
        return responses.findByReviewIdIn(list.stream().map(Review::getId).toList()).stream()
                .collect(Collectors.toMap(ReviewResponse::getReviewId, r -> r));
    }

    @Override
    public ReviewViews.Review adminView(Review r, Long orderNumber, ReviewResponse reply) {
        return new ReviewViews.Review(r.getId(), r.getOrderId(), orderNumber, r.getVendorId(), r.getRating(), r.getComment(),
                r.getReviewerName(), r.getCreatedAt(), r.getUpdatedAt(), null, r.isHidden(), r.getHiddenReason(),
                reply == null ? null : new ReviewViews.Reply(reply.getId(), reply.getText(), reply.getCreatedAt(), reply.getUpdatedAt(),
                        null, reply.isHidden(), reply.getHiddenReason()), photoUrls(r.getId()), null, null);
    }

    // --- internals

    private ShopRatingService.RatingTotals totals(UUID vendorId) {
        return jdbc.sql("select coalesce(sum(rating), 0)::int, count(*)::int from reviews where vendor_id = :v and hidden_at is null")
                .param("v", vendorId).query((rs, n) -> new ShopRatingService.RatingTotals(rs.getInt(1), rs.getInt(2))).single();
    }

    private Order ownOrder(UUID customerId, UUID orderId) {
        return orders.findByIdAndCustomerId(orderId, customerId)
                .orElseThrow(() -> BusinessException.notFound("ORDER_NOT_FOUND", "Không tìm thấy đơn hàng."));
    }

    /** The review of this order if the customer may still change it. */
    private Review editable(UUID orderId) {
        Review review = reviews.findByOrderId(orderId)
                .orElseThrow(() -> BusinessException.notFound("REVIEW_NOT_FOUND", "Đơn này chưa có đánh giá."));
        if (review.isHidden()) {
            // Otherwise a hidden review could be deleted and rewritten to dodge the moderator's decision.
            throw BusinessException.conflict("REVIEW_HIDDEN", "Đánh giá này đã bị ẩn nên không sửa hoặc xoá được.");
        }
        if (Instant.now().isAfter(review.getCreatedAt().plus(editWindow()))) {
            throw BusinessException.conflict("REVIEW_LOCKED", "Đã quá thời hạn sửa hoặc xoá đánh giá.");
        }
        return review;
    }

    private Review ownReview(UUID vendorId, UUID reviewId) {
        return reviews.findById(reviewId).filter(r -> r.getVendorId().equals(vendorId) && !r.isHidden())
                .orElseThrow(() -> BusinessException.notFound("REVIEW_NOT_FOUND", "Không tìm thấy đánh giá."));
    }

    private ReviewResponse editableResponse(UUID reviewId) {
        ReviewResponse reply = responses.findByReviewId(reviewId)
                .orElseThrow(() -> BusinessException.notFound("RESPONSE_NOT_FOUND", "Đánh giá này chưa có phản hồi."));
        if (reply.isHidden()) {
            throw BusinessException.conflict("RESPONSE_HIDDEN", "Phản hồi này đã bị ẩn nên không sửa hoặc xoá được.");
        }
        if (Instant.now().isAfter(reply.getCreatedAt().plus(editWindow()))) {
            throw BusinessException.conflict("RESPONSE_LOCKED", "Đã quá thời hạn sửa hoặc xoá phản hồi.");
        }
        return reply;
    }

    private Long number(Review review) {
        return numbers(List.of(review.getOrderId())).get(review.getOrderId());
    }

    private ReviewViews.Review customerView(Review r, Long orderNumber, ReviewResponse reply) {
        // A hidden reply is no longer shown to the customer.
        ReviewViews.Reply shown = reply == null || reply.isHidden() ? null
                : new ReviewViews.Reply(null, reply.getText(), reply.getCreatedAt(), reply.getUpdatedAt(), null, null, null);
        Instant until = r.isHidden() ? null : r.getCreatedAt().plus(editWindow());
        return new ReviewViews.Review(r.getId(), r.getOrderId(), orderNumber, r.getVendorId(), r.getRating(), r.getComment(),
                r.getReviewerName(), r.getCreatedAt(), r.getUpdatedAt(), until, r.isHidden(), r.getHiddenReason(), shown, photoUrls(r.getId()),
                photoKeys(r.getId()), null);
    }

    private ReviewViews.Review shopView(Review r, Long orderNumber, ReviewResponse reply) {
        ReviewViews.Reply shown = reply == null ? null : new ReviewViews.Reply(reply.getId(), reply.getText(), reply.getCreatedAt(),
                reply.getUpdatedAt(), reply.isHidden() ? null : reply.getCreatedAt().plus(editWindow()), reply.isHidden(),
                reply.getHiddenReason());
        return new ReviewViews.Review(r.getId(), r.getOrderId(), orderNumber, null, r.getRating(), r.getComment(), r.getReviewerName(),
                r.getCreatedAt(), r.getUpdatedAt(), null, null, null, shown, photoUrls(r.getId()), null, null);
    }

    private ReviewViews.Review publicView(Review r, ReviewResponse reply, List<String> photoUrls, Integer reviewerCount) {
        ReviewViews.Reply shown = reply == null || reply.isHidden() ? null
                : new ReviewViews.Reply(null, reply.getText(), reply.getCreatedAt(), reply.getUpdatedAt(), null, null, null);
        return new ReviewViews.Review(r.getId(), null, null, null, r.getRating(), r.getComment(), r.getReviewerName(), r.getCreatedAt(),
                r.getUpdatedAt(), null, null, null, shown, photoUrls, null, reviewerCount);
    }

    private static Sort newestFirst() {
        return Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));
    }

    private static void checkPage(int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_PAGE", "Trang hoặc kích thước trang không hợp lệ.");
        }
    }

    private static String clean(String comment) {
        return comment == null || comment.isBlank() ? null : comment.strip();
    }
}
