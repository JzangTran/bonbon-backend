package com.bonbon.backend.commerce.order.services;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.bonbon.backend.commerce.order.dto.FeedPage;
import com.bonbon.backend.commerce.order.models.OrderStatus;
import com.bonbon.backend.marketplace.merchant.services.ShopCatalogService.FeedCard;
import com.bonbon.backend.marketplace.merchant.services.ShopCatalogService.FeedDish;
import com.bonbon.backend.marketplace.merchant.services.ShopCatalogService.Shop;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What the "Hỏi AI" assistant (engagement) may read about ordering: the shops and dishes of the home page around a point, and the
 * customer's own latest order. Nothing here writes.
 */
@Service
public class AssistantLookups {

    private static final int FEED_PAGES = 2;
    private static final int DISHES_PER_SHOP = 5;

    private final HomeFeedService feed;
    private final ShopPreferenceService preferences;
    private final OrderService orders;

    AssistantLookups(HomeFeedService feed, ShopPreferenceService preferences, OrderService orders) {
        this.feed = feed;
        this.preferences = preferences;
        this.orders = orders;
    }

    @io.swagger.v3.oas.annotations.media.Schema(name = "AssistantNearbyDish")
    public record Dish(FeedDish dish, Shop shop) {
    }

    /**
     * {@code shops}: every shop delivering here, as the home page orders them (hidden ones left out); {@code dishes}: up to five of
     * each open shop. {@code outOfArea} when nobody delivers to the point.
     */
    public record Nearby(boolean outOfArea, List<Shop> shops, List<Dish> dishes) {
    }

    /** {@code open}: how many of the customer's orders are still under way. */
    public record LatestOrder(UUID id, long number, OrderStatus status, String shopName, int grandTotal, Instant placedAt, int open) {
    }

    public Nearby nearby(UUID customerId, double lat, double lng, Instant now) {
        Set<UUID> hidden = preferences.hiddenIds(customerId, now);
        List<FeedCard> cards = new ArrayList<>();
        for (int page = 0; page < FEED_PAGES; page++) {
            FeedPage result = feed.page(lat, lng, null, false, HomeFeedService.Filters.NONE, hidden, page, now);
            if (result.outOfArea()) {
                return new Nearby(true, List.of(), List.of());
            }
            cards.addAll(result.items());
            if (!result.hasMore()) {
                break;
            }
        }
        if (cards.isEmpty()) {
            return new Nearby(true, List.of(), List.of());
        }
        List<Dish> dishes = cards.stream().filter(card -> card.shop().open())
                .flatMap(card -> card.dishes().stream().limit(DISHES_PER_SHOP).map(dish -> new Dish(dish, card.shop()))).toList();
        return new Nearby(false, cards.stream().map(FeedCard::shop).toList(), dishes);
    }

    @Transactional(readOnly = true)
    public Optional<LatestOrder> latestOrder(UUID customerId) {
        var latest = orders.list(customerId, List.of(), 0, 1).items();
        if (latest.isEmpty()) {
            return Optional.empty();
        }
        var o = latest.getFirst();
        int open = (int) orders.list(customerId, OrderStatus.OPEN, 0, 1).total();
        return Optional.of(new LatestOrder(o.id(), o.number(), o.status(), o.shopName(), o.grandTotal(), o.placedAt(), open));
    }
}
