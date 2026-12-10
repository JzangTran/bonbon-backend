package com.bonbon.backend.commerce.order.services;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.geo.GeoDistance;
import com.bonbon.backend.shared.insight.InsightClient;
import com.bonbon.backend.marketplace.category.services.CategoryService;
import com.bonbon.backend.marketplace.merchant.services.ShopCatalogService;
import com.bonbon.backend.marketplace.merchant.services.ShopCatalogService.FeedEntry;
import com.bonbon.backend.marketplace.merchant.services.VoucherService;
import com.bonbon.backend.commerce.order.models.OrderStatus;
import com.bonbon.backend.commerce.order.dto.FeedPage;
import com.bonbon.backend.commerce.order.repository.OrderRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * The customer home page (owner decision 2026-11-03): shops 10 at a time, each with up to 10 dishes.
 *
 * <p>Working out which shops reach a point is the costly part, so it is done once per cell and kept for a few minutes: the
 * position is snapped to a cell of 0.01° (about 1.1 × 1.0 km), the database returns every shop whose radius could reach any point
 * of the cell (light rows: point, radius, rating, best discount), and that list is cached. Each request then only filters the
 * cached list for its exact point in memory (Haversine), sorts it and loads the 10 cards of its page. Without a position (a guest
 * who has not typed an address) there is one list for everyone, best rated first, cached the same way. The filters of the home
 * page work on that same cached list, so a filter costs no extra query beyond two short-lived sets of shop ids.
 *
 * <p>For a signed-in customer with a delivery point and nothing narrowed, the insight service reorders the list for them (what they
 * looked at lately, what they pay at this time of day, what they order at this hour): the first page asks insight and keeps that order
 * for the next pages, so loading more never repeats or skips a shop, and pulling the list down asks again. Held-back shops stay last,
 * equal scores keep the usual order (nearest first), and when insight cannot answer the list is simply the usual one.
 */
@Service
public class HomeFeedService {

    public static final int PAGE_SIZE = 10;
    private static final double CELL_DEG = 0.01;
    /** Half the diagonal of a cell, rounded up: any point of the cell is within this of its centre. */
    private static final double CELL_REACH_KM = 0.8;
    private static final Duration AREA_TTL = Duration.ofMinutes(3);
    private static final Duration TOP_TTL = Duration.ofMinutes(10);
    private static final int MAX_CACHED_LISTS = 5_000;
    /** A shop with few reviews is pulled towards the average, so one 5-star review does not top the list. */
    private static final int PRIOR_REVIEWS = 5;
    static final int MAX_EXCLUDED = 100;
    /** "Từ 4.4": the average of a shop's reviews, for a shop that has some. */
    private static final double HIGHLY_RATED = 4.4;
    /** "Gần đây": close enough to reach on foot. */
    private static final double NEARBY_KM = 2;
    /** "Bán chạy": delivered orders within the last 30 days. */
    private static final int BEST_SELLER_ORDERS = 10;
    private static final Duration BEST_SELLER_WINDOW = Duration.ofDays(30);
    private static final Duration BEST_SELLER_TTL = Duration.ofMinutes(10);
    /** How many shops insight orders (the rest follow in the usual order), and how long a customer's order is kept for "load more". */
    static final int MAX_PERSONAL = 300;
    private static final Duration PERSONAL_TTL = Duration.ofMinutes(15);

    private final ShopCatalogService shops;
    private final CategoryService categories;
    private final VoucherService vouchers;
    private final OrderRepository orders;
    private final InsightClient insight;
    private final Map<String, Personal> personal = new ConcurrentHashMap<>();
    private final Map<String, CachedIds> idSets = new ConcurrentHashMap<>();
    private final Map<String, Cached> cache = new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Cached> eldest) {
            return size() > MAX_CACHED_LISTS;
        }
    };

    HomeFeedService(ShopCatalogService shops, CategoryService categories, VoucherService vouchers, OrderRepository orders, InsightClient insight) {
        this.shops = shops;
        this.categories = categories;
        this.vouchers = vouchers;
        this.orders = orders;
        this.insight = insight;
    }

    /**
     * What the customer narrowed the home page to. {@code byRating}: best rated first instead of the usual order. The others each
     * leave shops out, and together a shop has to pass them all. {@code nearby} needs a position; without one it does nothing.
     * {@code query}: shops whose name or one of whose dishes matches it, accents ignored (the search bar of a scope page); it too
     * needs a position. Blank counts as none.
     */
    public record Filters(boolean byRating, boolean highlyRated, boolean promotions, boolean bestSellers, boolean nearby, String query) {
        public static final Filters NONE = new Filters(false, false, false, false, false, null);

        public Filters {
            query = query == null || query.isBlank() ? null : query.strip();
        }

        public Filters(boolean byRating, boolean highlyRated, boolean promotions, boolean bestSellers, boolean nearby) {
            this(byRating, highlyRated, promotions, bestSellers, nearby, null);
        }
    }

    /**
     * One page of the home page. {@code displayCategoryIds}: shops with a dish in any of them, null or empty for all. {@code deals}:
     * only shops with a discounted dish, biggest discount first. {@code excluded}: shops left out (the customer's hidden shops, or
     * a guest's, kept on the phone).
     */
    public FeedPage page(Double lat, Double lng, Set<UUID> displayCategoryIds, boolean deals, Filters filters, Set<UUID> excluded, int page, Instant now) {
        return page(lat, lng, displayCategoryIds, deals, filters, excluded, page, null, now);
    }

    /** The same for a signed-in customer ({@code customerId}), whose plain list insight may order for them. */
    public FeedPage page(Double lat, Double lng, Set<UUID> displayCategoryIds, boolean deals, Filters filters, Set<UUID> excluded, int page,
            UUID customerId, Instant now) {
        if ((lat == null) != (lng == null)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_POSITION", "Cần cả vĩ độ và kinh độ.");
        }
        if (lat != null && (lat.isNaN() || lng.isNaN() || lat < -90 || lat > 90 || lng < -180 || lng > 180)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_POSITION", "Toạ độ không hợp lệ.");
        }
        if (page < 0 || page > 1_000) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_PAGE", "Trang không hợp lệ.");
        }
        Set<UUID> chosen = displayCategoryIds == null || displayCategoryIds.isEmpty() ? null : new TreeSet<>(displayCategoryIds);
        List<FeedEntry> entries = lat == null ? topRated(chosen, now) : reaching(lat, lng, chosen, now);
        // nobody delivers here (owner decision 2026-11-12): show the nearest shops anyway, to look at but not to order from
        boolean outOfArea = lat != null && entries.isEmpty();
        if (outOfArea) {
            entries = topRated(chosen, now).stream()
                    .sorted(Comparator.comparingDouble(e -> GeoDistance.haversineKm(lat, lng, e.lat(), e.lng())))
                    .toList();
        }
        int dealMax = entries.stream().filter(e -> !excluded.contains(e.id())).mapToInt(FeedEntry::maxDiscountPercent).max().orElse(0);
        var stream = entries.stream().filter(e -> !excluded.contains(e.id()));
        if (filters.highlyRated()) {
            stream = stream.filter(e -> e.ratingCount() > 0 && (double) e.ratingSum() / e.ratingCount() >= HIGHLY_RATED);
        }
        if (filters.promotions()) {
            Set<UUID> withVouchers = idSet("vouchers", AREA_TTL, now, vouchers::shopsWithOffers);
            stream = stream.filter(e -> e.maxDiscountPercent() > 0 || withVouchers.contains(e.id()));
        }
        if (filters.bestSellers()) {
            Set<UUID> sellers = idSet("best-sellers", BEST_SELLER_TTL, now, () -> Set.copyOf(
                    orders.findVendorsWithOrders(OrderStatus.DELIVERED, now.minus(BEST_SELLER_WINDOW), BEST_SELLER_ORDERS)));
            stream = stream.filter(e -> sellers.contains(e.id()));
        }
        if (filters.nearby() && lat != null) {
            stream = stream.filter(e -> GeoDistance.haversineKm(lat, lng, e.lat(), e.lng()) <= NEARBY_KM);
        }
        if (filters.query() != null && lat != null) {
            Set<UUID> matching = shops.shopsInArea(lat, lng, filters.query(), null).stream().map(ShopCatalogService.Shop::id).collect(java.util.stream.Collectors.toSet());
            stream = stream.filter(e -> matching.contains(e.id()));
        }
        if (filters.byRating()) {
            stream = bestRatedFirst(stream.toList()).stream();
        }
        if (deals) {
            stream = stream.filter(e -> e.maxDiscountPercent() > 0)
                    .sorted(Comparator.comparing(FeedEntry::restricted).thenComparing(Comparator.comparingInt(FeedEntry::maxDiscountPercent).reversed()));
        }
        List<FeedEntry> ordered = stream.toList();
        Personal mine = null;
        if (customerId != null && lat != null && chosen == null && !deals && filters.equals(Filters.NONE) && !outOfArea && ordered.size() > 1) {
            mine = personal(customerId, lat, lng, ordered, page, now);
            if (mine != null) {
                ordered = mine.apply(ordered);
            }
        }
        int from = Math.min(page * PAGE_SIZE, ordered.size());
        int to = Math.min(from + PAGE_SIZE, ordered.size());
        List<UUID> ids = ordered.subList(from, to).stream().map(FeedEntry::id).toList();
        Map<UUID, List<UUID>> fits = mine == null ? Map.of() : mine.dishes();
        List<UUID> firstDishes = ids.stream().flatMap(id -> fits.getOrDefault(id, List.of()).stream()).toList();
        return new FeedPage(shops.feedCards(ids, lat, lng, firstDishes), page, PAGE_SIZE, to < ordered.size(), ordered.size(), dealMax, outOfArea);
    }

    /**
     * The customer's own order of this list: asked of insight on the first page, reused for the pages after it while the customer
     * stays at the same point. Null when insight has nothing to say.
     */
    private Personal personal(UUID customerId, double lat, double lng, List<FeedEntry> ordered, int page, Instant now) {
        String key = "%s:%.4f:%.4f".formatted(customerId, lat, lng);
        Personal kept = personal.get(key);
        if (page > 0 && kept != null && kept.until().isAfter(now)) {
            return kept;
        }
        List<FeedEntry> head = ordered.subList(0, Math.min(MAX_PERSONAL, ordered.size()));
        var ranking = insight.rankHome(customerId, head.stream().map(FeedEntry::id).toList(), now).orElse(null);
        if (ranking == null) {
            personal.remove(key);
            return null;
        }
        Map<UUID, Integer> usual = new java.util.HashMap<>();
        for (int i = 0; i < head.size(); i++) {
            usual.put(head.get(i).id(), i);
        }
        List<UUID> order = head.stream()
                .sorted(Comparator.comparing(FeedEntry::restricted)
                        .thenComparing(Comparator.comparingDouble((FeedEntry e) -> ranking.scores().getOrDefault(e.id(), 0.0)).reversed())
                        .thenComparingInt(e -> usual.get(e.id())))
                .map(FeedEntry::id).toList();
        Personal fresh = new Personal(order, ranking.dishes(), now.plus(PERSONAL_TTL));
        if (personal.size() > MAX_CACHED_LISTS) {
            personal.values().removeIf(p -> !p.until().isAfter(now));
        }
        personal.put(key, fresh);
        return fresh;
    }

    /** A customer's order of their list: shops in {@code order} first in that order, any other after in the usual order. */
    private record Personal(List<UUID> order, Map<UUID, List<UUID>> dishes, Instant until) {

        List<FeedEntry> apply(List<FeedEntry> entries) {
            Map<UUID, Integer> rank = new java.util.HashMap<>();
            for (int i = 0; i < order.size(); i++) {
                rank.put(order.get(i), i);
            }
            List<FeedEntry> ranked = new ArrayList<>(entries.stream().filter(e -> rank.containsKey(e.id())).toList());
            ranked.sort(Comparator.comparingInt(e -> rank.get(e.id())));
            entries.stream().filter(e -> !rank.containsKey(e.id())).forEach(ranked::add);
            return ranked;
        }
    }

    /** Shops whose own radius covers the exact point: held-back shops last, then nearest first. */
    private List<FeedEntry> reaching(double lat, double lng, Set<UUID> displayCategoryIds, Instant now) {
        double cellLat = (Math.floor(lat / CELL_DEG) + 0.5) * CELL_DEG;
        double cellLng = (Math.floor(lng / CELL_DEG) + 0.5) * CELL_DEG;
        String key = "area:%.3f:%.3f:%s".formatted(cellLat, cellLng, displayCategoryIds);
        List<FeedEntry> candidates = cached(key, AREA_TTL, now,
                () -> shops.feedEntries(cellLat, cellLng, CELL_REACH_KM, leaves(displayCategoryIds)));
        return candidates.stream()
                .filter(e -> GeoDistance.haversineKm(lat, lng, e.lat(), e.lng()) <= e.radiusKm())
                .sorted(Comparator.comparing(FeedEntry::restricted)
                        .thenComparingDouble(e -> GeoDistance.haversineKm(lat, lng, e.lat(), e.lng())))
                .toList();
    }

    /** Every shop, best rated first (the average pulled towards the overall average by a few imagined reviews). */
    private List<FeedEntry> topRated(Set<UUID> displayCategoryIds, Instant now) {
        return cached("top:" + displayCategoryIds, TOP_TTL, now, () -> bestRatedFirst(shops.feedEntries(null, null, 0, leaves(displayCategoryIds))));
    }

    private static List<FeedEntry> bestRatedFirst(List<FeedEntry> entries) {
        long sum = entries.stream().mapToLong(FeedEntry::ratingSum).sum();
        long count = entries.stream().mapToLong(FeedEntry::ratingCount).sum();
        double mean = count == 0 ? 0 : (double) sum / count;
        return entries.stream().sorted(Comparator.comparing(FeedEntry::restricted)
                .thenComparing(Comparator.comparingDouble((FeedEntry e) ->
                        (PRIOR_REVIEWS * mean + e.ratingSum()) / (PRIOR_REVIEWS + e.ratingCount())).reversed())
                .thenComparing(Comparator.comparingInt(FeedEntry::ratingCount).reversed())).toList();
    }

    private Set<UUID> leaves(Set<UUID> displayCategoryIds) {
        if (displayCategoryIds == null) {
            return null;
        }
        Set<UUID> leaves = new HashSet<>();
        displayCategoryIds.forEach(id -> leaves.addAll(categories.displayCategoryLeaves(id)));
        return leaves;
    }

    private Set<UUID> idSet(String key, Duration ttl, Instant now, java.util.function.Supplier<Set<UUID>> load) {
        CachedIds hit = idSets.get(key);
        if (hit != null && hit.until().isAfter(now)) {
            return hit.ids();
        }
        Set<UUID> loaded = load.get();
        idSets.put(key, new CachedIds(loaded, now.plus(ttl)));
        return loaded;
    }

    private List<FeedEntry> cached(String key, Duration ttl, Instant now, java.util.function.Supplier<List<FeedEntry>> load) {
        synchronized (cache) {
            Cached hit = cache.get(key);
            if (hit != null && hit.until().isAfter(now)) {
                return hit.entries();
            }
        }
        List<FeedEntry> loaded = List.copyOf(load.get());
        synchronized (cache) {
            cache.put(key, new Cached(loaded, now.plus(ttl)));
        }
        return loaded;
    }

    /** Drops every cached list (tests; a shop that must disappear at once). */
    public void clearCache() {
        synchronized (cache) {
            cache.clear();
        }
        idSets.clear();
        personal.clear();
    }

    private record Cached(List<FeedEntry> entries, Instant until) {
    }

    private record CachedIds(Set<UUID> ids, Instant until) {
    }
}
