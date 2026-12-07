package com.bonbon.backend.marketplace.merchant.services;


import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * What the order module needs from a shop to validate and price an order: the shop as it is right now, its
 * orderable dishes with their option groups, and the stock counter. Prices come from here, never from a client.
 */
public interface ShopOrderingService {

    /** The approved shop this user owns, if any. */
    Optional<UUID> approvedVendorOwnedBy(UUID ownerUserId);

    /**
     * The shop this user owns while it is approved, suspended or closing: such a shop takes no new orders but can still finish the ones
     * in progress and read what it earns and why it was suspended or is closing.
     */
    Optional<UUID> operatingVendorOwnedBy(UUID ownerUserId);

    /** The user who owns this shop, whatever its status (to tell them something). */
    Optional<UUID> ownerOf(UUID vendorId);

    /** The shop, or empty when it does not exist or is not approved. */
    Optional<OrderableShop> shop(UUID vendorId);

    /** Where the shop is, whatever its status (a suspended shop still delivers the orders it took); empty when it has no position. */
    Optional<ShopLocation> location(UUID vendorId);

    record ShopLocation(double lat, double lng) {
    }

    /** The shop's current dishes among {@code dishIds}; archived or foreign ids are simply absent. */
    Map<UUID, OrderableDish> dishes(UUID vendorId, Collection<UUID> dishIds);

    /** Takes {@code quantity} from the dish stock; false when fewer are left. Dishes without stock always succeed. */
    boolean takeStock(UUID dishId, int quantity);

    /** Gives portions back (cancelled or rejected order). Dishes without stock ignore it. */
    void returnStock(UUID dishId, int quantity);

    /**
     * The bank account the shop receives money on (its payout account), the account number in clear: shown to a customer who pays
     * this shop by bank transfer. Empty when the shop has none.
     */
    Optional<ReceivingAccount> receivingAccount(UUID vendorId);

    record ReceivingAccount(String bankName, String accountNumber, String holderName) {
    }

    /** {@code open} is the one rule of pause-orders.md: approved, accepting orders and inside an opening window now. */
    record OrderableShop(UUID id, UUID ownerUserId, String name, double lat, double lng, double radiusKm, int deliveryFee,
            Integer freeDeliveryThreshold, Integer minOrderValue, boolean open) {
    }

    /** {@code orderable} is false when the dish is switched off, out of stock, or a required group cannot be filled. */
    record OrderableDish(UUID id, String name, int price, UUID categoryId, boolean orderable, List<OrderableGroup> groups) {
    }

    record OrderableGroup(UUID id, String name, int min, int max, List<OrderableOption> options) {
    }

    record OrderableOption(UUID id, String name, int priceDelta, boolean available) {
    }
}
