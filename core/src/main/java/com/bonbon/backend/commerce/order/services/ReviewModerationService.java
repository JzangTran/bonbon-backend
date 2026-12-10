package com.bonbon.backend.commerce.order.services;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.commerce.order.models.ReviewViews;
import com.bonbon.backend.commerce.order.entity.Review;
import com.bonbon.backend.commerce.order.entity.ReviewResponse;
import com.bonbon.backend.commerce.order.repository.ReviewRepository;
import com.bonbon.backend.commerce.order.repository.ReviewResponseRepository;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.bonbon.backend.shared.persistence.SqlFilter;
import com.bonbon.backend.commerce.order.dto.ReviewFilter;

/**
 * An administrator hiding or restoring a review or a shop's reply (moderate-review.md). Nothing is deleted: the row
 * keeps its state and every action is also appended to {@code review_moderation_log} with who and why.
 */
@Service
public class ReviewModerationService {

    private static final int MAX_PAGE_SIZE = 100;

    private final ReviewRepository reviews;
    private final ReviewResponseRepository responses;
    private final ReviewService reviewService;
    private final JdbcClient jdbc;

    ReviewModerationService(ReviewRepository reviews, ReviewResponseRepository responses, ReviewService reviewService, JdbcClient jdbc) {
        this.reviews = reviews;
        this.responses = responses;
        this.reviewService = reviewService;
        this.jdbc = jdbc;
    }

    /** Newest first; {@code hidden} and {@code maxRating} (for finding bad reviews) and {@code vendorId} are all optional. */
    @Transactional(readOnly = true)
    public ReviewViews.Page list(UUID vendorId, Boolean hidden, Integer maxRating, int page, int size) {
        return list(vendorId, hidden, maxRating, ReviewFilter.NONE, page, size);
    }

    @Transactional(readOnly = true)
    public ReviewViews.Page list(UUID vendorId, Boolean hidden, Integer maxRating, ReviewFilter filter, int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_PAGE", "Trang hoặc kích thước trang không hợp lệ.");
        }
        SqlFilter.range(filter.minRating(), maxRating, "số sao");
        SqlFilter where = new SqlFilter().and("vendor_id = :p", vendorId)
                .flag(hidden, "hidden_at is not null", "hidden_at is null")
                .and("rating <= :p", maxRating)
                .and("rating >= :p", filter.minRating())
                .flag(filter.replied(), "exists (select 1 from review_responses x where x.review_id = reviews.id)",
                        "not exists (select 1 from review_responses x where x.review_id = reviews.id)")
                .flag(filter.withComment(), "nullif(btrim(comment), '') is not null", "nullif(btrim(comment), '') is null")
                .search(filter.q(), null, "comment", "reviewer_name")
                .between("created_at", filter.createdFrom(), filter.createdTo());
        Map<String, Object> params = where.params();
        long total = jdbc.sql("select count(*) from reviews" + where.sql()).params(params).query(Long.class).single();
        List<UUID> ids = jdbc.sql("select id from reviews" + where.sql() + " order by created_at desc, id desc limit :limit offset :offset")
                .params(params).param("limit", size).param("offset", (long) page * size).query(UUID.class).list();
        Map<UUID, Review> byId = new HashMap<>();
        reviews.findAllById(ids).forEach(r -> byId.put(r.getId(), r));
        List<Review> ordered = new ArrayList<>();
        ids.forEach(id -> ordered.add(byId.get(id)));
        Map<UUID, ReviewResponse> replies = reviewService.repliesOf(ordered);
        Map<UUID, Long> numbers = reviewService.numbers(ordered.stream().map(Review::getOrderId).toList());
        List<ReviewViews.Review> items = ordered.stream()
                .map(r -> reviewService.adminView(r, numbers.get(r.getOrderId()), replies.get(r.getId()))).toList();
        return new ReviewViews.Page(items, page, size, total, null, null, null);
    }

    @Transactional
    public ReviewViews.Review hideReview(UUID adminId, UUID reviewId, String reason) {
        Review review = review(reviewId);
        if (review.isHidden()) {
            throw BusinessException.conflict("ALREADY_HIDDEN", "Đánh giá này đã bị ẩn.");
        }
        review.hide(reason.strip(), adminId, Instant.now());
        reviews.saveAndFlush(review);
        log("REVIEW", reviewId, "HIDE", reason.strip(), adminId);
        reviewService.refreshRating(review.getVendorId());
        return view(review);
    }

    @Transactional
    public ReviewViews.Review unhideReview(UUID adminId, UUID reviewId) {
        Review review = review(reviewId);
        if (!review.isHidden()) {
            throw BusinessException.conflict("NOT_HIDDEN", "Đánh giá này không bị ẩn.");
        }
        review.unhide();
        reviews.saveAndFlush(review);
        log("REVIEW", reviewId, "UNHIDE", null, adminId);
        reviewService.refreshRating(review.getVendorId());
        return view(review);
    }

    @Transactional
    public ReviewViews.Review hideResponse(UUID adminId, UUID responseId, String reason) {
        ReviewResponse reply = response(responseId);
        if (reply.isHidden()) {
            throw BusinessException.conflict("ALREADY_HIDDEN", "Phản hồi này đã bị ẩn.");
        }
        reply.hide(reason.strip(), adminId, Instant.now());
        responses.saveAndFlush(reply);
        log("RESPONSE", responseId, "HIDE", reason.strip(), adminId);
        return view(review(reply.getReviewId()));
    }

    @Transactional
    public ReviewViews.Review unhideResponse(UUID adminId, UUID responseId) {
        ReviewResponse reply = response(responseId);
        if (!reply.isHidden()) {
            throw BusinessException.conflict("NOT_HIDDEN", "Phản hồi này không bị ẩn.");
        }
        reply.unhide();
        responses.saveAndFlush(reply);
        log("RESPONSE", responseId, "UNHIDE", null, adminId);
        return view(review(reply.getReviewId()));
    }

    private Review review(UUID id) {
        return reviews.findById(id).orElseThrow(() -> BusinessException.notFound("REVIEW_NOT_FOUND", "Không tìm thấy đánh giá."));
    }

    private ReviewResponse response(UUID id) {
        return responses.findById(id).orElseThrow(() -> BusinessException.notFound("RESPONSE_NOT_FOUND", "Không tìm thấy phản hồi."));
    }

    private ReviewViews.Review view(Review review) {
        return reviewService.adminView(review, reviewService.numbers(List.of(review.getOrderId())).get(review.getOrderId()),
                responses.findByReviewId(review.getId()).orElse(null));
    }

    private void log(String targetType, UUID targetId, String action, String reason, UUID adminId) {
        jdbc.sql("insert into review_moderation_log (target_type, target_id, action, reason, admin_id) values (:t, :id, :a, :r, :admin)")
                .param("t", targetType).param("id", targetId).param("a", action).param("r", reason).param("admin", adminId).update();
    }
}
