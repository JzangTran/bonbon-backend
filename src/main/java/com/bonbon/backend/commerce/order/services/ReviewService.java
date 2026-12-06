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
import com.bonbon.backend.commerce.order.OrderStatus;
import com.bonbon.backend.commerce.order.ReviewViews;
import com.bonbon.backend.commerce.order.services.ReviewService;
import com.bonbon.backend.commerce.order.entity.Order;
import com.bonbon.backend.commerce.order.entity.Review;
import com.bonbon.backend.commerce.order.entity.ReviewResponse;
import com.bonbon.backend.commerce.order.repository.OrderRepository;
import com.bonbon.backend.commerce.order.repository.ReviewRepository;
import com.bonbon.backend.commerce.order.repository.ReviewResponseRepository;

import com.bonbon.backend.commerce.order.*;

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

    ReviewViews.Review post(UUID customerId, UUID orderId, int rating, String comment);

    ReviewViews.Review mine(UUID customerId, UUID orderId);

    ReviewViews.Review edit(UUID customerId, UUID orderId, int rating, String comment);

    void delete(UUID customerId, UUID orderId);

    ReviewViews.Page forShop(UUID vendorId, int page, int size);

    void refreshRating(UUID vendorId);

    Map<UUID, Long> numbers(Collection<UUID> orderIds);

    Map<UUID, ReviewResponse> repliesOf(Collection<Review> list);

    ReviewViews.Review adminView(Review r, Long orderNumber, ReviewResponse reply);
}
