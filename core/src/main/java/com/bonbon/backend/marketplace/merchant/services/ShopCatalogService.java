package com.bonbon.backend.marketplace.merchant.services;


import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * What other modules may read about shops that customers can browse: only {@code APPROVED} shops, and only
 * what is public. The shop's own management API stays inside this module.
 */
public interface ShopCatalogService {

    /**
     * Shops whose own delivery radius covers the point, open ones first, then nearest first. {@code query}
     * (shop or dish name, ignoring case and diacritics) and {@code categoryIds} (a dish category and its
     * descendants) narrow the result; both may be null.
     */
    List<Shop> shopsInArea(double lat, double lng, String query, java.util.Set<UUID> categoryIds);

    /**
     * The home page's raw material, light enough to cache: every approved shop with a dish to order (in {@code categoryIds} when
     * given), with its point, radius, rating and best discount. With {@code lat}/{@code lng}, only shops whose radius could reach
     * a point within {@code reachKm} of it (the caller checks the exact point); without, every shop.
     */
    List<FeedEntry> feedEntries(Double lat, Double lng, double reachKm, java.util.Set<UUID> categoryIds);

    /** The cards of a page of the home page, in the order of {@code ids}: the shop and up to 10 dishes it has now, discounted first. */
    default List<FeedCard> feedCards(List<UUID> ids, Double lat, Double lng) {
        return feedCards(ids, lat, lng, List.of());
    }

    /** The same, with {@code firstDishes} (best first, any shop) ahead of the others in each card: the dishes that fit the customer. */
    List<FeedCard> feedCards(List<UUID> ids, Double lat, Double lng, List<UUID> firstDishes);

    /**
     * {@code restricted}: the shop is held back (unpaid commission, performance) and goes last. {@code maxDiscountPercent} is the
     * best "Giảm X%" among its dishes on sale now, 0 when none.
     */
    record FeedEntry(UUID id, double lat, double lng, double radiusKm, int ratingSum, int ratingCount, int maxDiscountPercent,
            boolean restricted) {
    }

    /** {@code deals}: the shop's vouchers a customer can use now, soonest ending first (the same as {@code /api/vendors/{id}/vouchers}). */
    record FeedCard(Shop shop, List<FeedDish> dishes, List<VoucherService.Offer> deals) {
    }

    record FeedDish(UUID id, String name, String photoUrl, int price, Integer originalPrice, int discountPercent) {
    }

    /** The shop's menu, or empty when the shop does not exist or is not approved. */
    Optional<ShopMenu> menu(UUID shopId, Double lat, Double lng);

    /** Whether an approved shop is open now and when that next changes (Vietnam time, "HH:mm"; {@code opensDay} 1 is Monday). */
    Optional<ShopSchedule> schedule(UUID shopId);

    record ShopSchedule(boolean open, String closesAt, Integer opensDay, String opensAt) {
    }

    /** How to reach an approved shop: its phone, its web page and where it is. */
    Optional<ShopContact> contact(UUID shopId);

    record ShopContact(String phone, String website, Double lat, Double lng) {
    }

    /**
     * {@code distanceKm} is null when the caller gave no position. {@code open} is the one rule of pause-orders.md.
     * {@code ratingAverage} (one decimal) is null while the shop has no visible review.
     */
    record Shop(
            UUID id,
            String name,
            String logoUrl,
            String coverUrl,
            String address,
            Double distanceKm,
            boolean open,
            BigDecimal deliveryRadiusKm,
            Integer deliveryFee,
            Integer freeDeliveryThreshold,
            Integer minOrderValue,
            Double ratingAverage,
            int ratingCount) {
    }

    record ShopMenu(Shop shop, List<Section> sections) {
    }

    record Section(UUID id, String name, List<Item> items) {
    }

    /** {@code soldOut} is effective (switched off, no stock, or a required group cannot be filled); stock itself is never shown. */
    record Item(UUID id, String name, String description, int price, Integer originalPrice, int discountPercent, String photoUrl,
            boolean soldOut, List<MenuOptionGroup> optionGroups) {
    }

    record MenuOptionGroup(UUID id, String name, int min, int max, List<MenuOption> options) {
    }

    record MenuOption(UUID id, String name, int priceDelta, boolean available, boolean defaultChoice) {
    }
}
