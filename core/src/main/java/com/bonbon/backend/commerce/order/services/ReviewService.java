package com.bonbon.backend.commerce.order.services;



import com.bonbon.backend.commerce.order.services.*;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import com.bonbon.backend.shared.exception.BusinessException;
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


import java.util.UUID;

import com.bonbon.backend.shared.persistence.ActorType;

/**
 * A shop reading the reviews of its own orders and replying to them (respond-to-review.md). Every call is scoped
 * to one shop: a review of another shop is simply not found. The caller has already proved it acts for
 * {@code vendorId}.
 */
public interface ReviewService {

    /** Newest first; hidden reviews never appear. {@code unrepliedOnly} narrows it to the ones still waiting for a reply. */
    ReviewViews.Page list(UUID vendorId, boolean unrepliedOnly, int page, int size);

    /** The one reply to a review; only while there is none yet. */
    ReviewViews.Review respond(UUID vendorId, UUID reviewId, String text, ActorType by, UUID actorId);

    /** Rewrites the reply, within the same 24 hours as the customer's own edit window. */
    ReviewViews.Review editResponse(UUID vendorId, UUID reviewId, String text, ActorType by, UUID actorId);

    /** Removes the reply, within the edit window. */
    void deleteResponse(UUID vendorId, UUID reviewId);

    ReviewViews.Review post(UUID customerId, UUID orderId, int rating, String comment, java.util.List<String> photoKeys);

    ReviewViews.Review mine(UUID customerId, UUID orderId);

    ReviewViews.Review edit(UUID customerId, UUID orderId, int rating, String comment, java.util.List<String> photoKeys);

    void delete(UUID customerId, UUID orderId);

    /** {@code topRated}: highest stars first (newest among equals); otherwise newest first. */
    ReviewViews.Page forShop(UUID vendorId, boolean topRated, boolean withPhotosOnly, int page, int size);

    /** A photo the customer is about to add to a review; the key goes into {@code photoKeys}. */
    ReviewViews.PhotoUpload uploadPhoto(UUID customerId, org.springframework.web.multipart.MultipartFile file);

    void refreshRating(UUID vendorId);

    Map<UUID, Long> numbers(Collection<UUID> orderIds);

    Map<UUID, ReviewResponse> repliesOf(Collection<Review> list);

    ReviewViews.Review adminView(Review r, Long orderNumber, ReviewResponse reply);
}
