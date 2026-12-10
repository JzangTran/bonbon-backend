package com.bonbon.backend.commerce.order.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.bonbon.backend.commerce.order.models.OrderStatus;
import com.bonbon.backend.commerce.order.entity.Order;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrderRepository extends JpaRepository<Order, UUID> {

    Optional<Order> findByCustomerIdAndIdempotencyKey(UUID customerId, String idempotencyKey);

    Optional<Order> findByIdAndCustomerId(UUID id, UUID customerId);

    long countByCustomerIdAndStatusIn(UUID customerId, Collection<OrderStatus> statuses);

    long countByCustomerIdAndVoucherIdAndStatusNotIn(UUID customerId, UUID voucherId, Collection<OrderStatus> statuses);

    /** Shops with at least this many orders in this status since then. */
    /** The shop's orders since then by day of the week (1 Monday) and hour, in Vietnam time. */
    @Query(value = """
            select cast(extract(isodow from o.placed_at at time zone 'Asia/Ho_Chi_Minh') as int),
                   cast(extract(hour from o.placed_at at time zone 'Asia/Ho_Chi_Minh') as int), count(*)
            from ordering.orders o where o.vendor_id = :vendorId and o.placed_at >= :since group by 1, 2""", nativeQuery = true)
    List<Object[]> countByDayAndHour(@Param("vendorId") UUID vendorId, @Param("since") Instant since);

    /** The shop's dishes by portions delivered since then, most first. */
    @Query(value = """
            select i.menu_item_id from ordering.order_items i join ordering.orders o on o.id = i.order_id
            where o.vendor_id = :vendorId and o.status = 'DELIVERED' and o.placed_at >= :since
            group by i.menu_item_id order by sum(i.quantity) desc, i.menu_item_id limit 20""", nativeQuery = true)
    List<UUID> topDishes(@Param("vendorId") UUID vendorId, @Param("since") Instant since);

    @Query("select o.vendorId from Order o where o.status = :status and o.placedAt >= :since group by o.vendorId having count(o) >= :minimum")
    List<UUID> findVendorsWithOrders(@Param("status") OrderStatus status, @Param("since") Instant since, @Param("minimum") long minimum);

    @Query("select o from Order o where o.customerId = :customerId order by o.placedAt desc")
    Page<Order> findForCustomer(@Param("customerId") UUID customerId, Pageable pageable);

    @Query("select o from Order o where o.customerId = :customerId and o.status in :statuses order by o.placedAt desc")
    Page<Order> findForCustomerWithStatus(@Param("customerId") UUID customerId,
            @Param("statuses") Collection<OrderStatus> statuses, Pageable pageable);

    /** For the orders that came from a group cart: how many people chose dishes in each. */
    @Query("select i.order.id, count(distinct i.memberId) from OrderItem i where i.order.id in :orderIds and i.memberId is not null group by i.order.id")
    List<Object[]> groupSizes(@Param("orderIds") Collection<UUID> orderIds);

    /** Whether a line of this order was chosen by this customer (a member of the group cart it came from). */
    @Query("select count(i) > 0 from OrderItem i where i.order.id = :orderId and i.memberId = :memberId")
    boolean hasMemberLine(@Param("orderId") UUID orderId, @Param("memberId") UUID memberId);

    /** One row per line, in order, for the list previews (avoids loading every item graph for a page of orders). */
    @Query("select i.order.id, i.name, i.quantity from OrderItem i where i.order.id in :orderIds order by i.order.id, i.position")
    List<Object[]> linePreviews(@Param("orderIds") Collection<UUID> orderIds);

    Optional<Order> findByIdAndVendorId(UUID id, UUID vendorId);

    Optional<Order> findByVendorIdAndNumber(UUID vendorId, Long number);

    /**
     * The one conditional update behind every status change: it only happens when the order is still in
     * {@code from}. Zero rows means somebody else moved it first. Timestamps and payment status are only set
     * when given.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update Order o set o.status = :to, o.version = o.version + 1, o.updatedAt = :now,
                   o.confirmedAt = coalesce(:confirmedAt, o.confirmedAt),
                   o.outForDeliveryAt = coalesce(:outForDeliveryAt, o.outForDeliveryAt),
                   o.finishedAt = coalesce(:finishedAt, o.finishedAt),
                   o.placedAt = coalesce(:placedAt, o.placedAt),
                   o.paymentStatus = coalesce(:paymentStatus, o.paymentStatus)
            where o.id = :id and o.status = :from""")
    int transition(@Param("id") UUID id, @Param("from") OrderStatus from, @Param("to") OrderStatus to, @Param("now") Instant now,
            @Param("confirmedAt") Instant confirmedAt, @Param("outForDeliveryAt") Instant outForDeliveryAt,
            @Param("finishedAt") Instant finishedAt, @Param("placedAt") Instant placedAt, @Param("paymentStatus") String paymentStatus);

    @Query("select o from Order o where o.vendorId = :vendorId and o.status in :statuses and o.placedAt >= :from and o.placedAt < :to")
    Page<Order> findForVendor(@Param("vendorId") UUID vendorId, @Param("statuses") Collection<OrderStatus> statuses,
            @Param("from") Instant from, @Param("to") Instant to, Pageable pageable);

    /** New orders the shop has left unanswered since before {@code cutoff}, oldest first. */
    @Query("select o.id from Order o where o.status = 'PLACED' and o.placedAt < :cutoff order by o.placedAt")
    List<UUID> unansweredSince(@Param("cutoff") Instant cutoff, Pageable limit);

    /** Confirmed orders that have not left the kitchen since before {@code cutoff}. */
    @Query("select o.id from Order o where o.status in ('CONFIRMED', 'PREPARING') and o.confirmedAt < :cutoff order by o.confirmedAt")
    List<UUID> notHandedOverSince(@Param("cutoff") Instant cutoff, Pageable limit);

    /** Orders out for delivery since before {@code cutoff} that nobody has closed and no case is holding. */
    @Query("select o.id from Order o where o.status = 'OUT_FOR_DELIVERY' and o.incidentHold = false and o.outForDeliveryAt < :cutoff order by o.outForDeliveryAt")
    List<UUID> undeliveredSince(@Param("cutoff") Instant cutoff, Pageable limit);

    /** Online orders still waiting for payment since before {@code cutoff}, oldest first. */
    @Query("select o.id from Order o where o.status = 'PENDING_PAYMENT' and o.placedAt < :cutoff order by o.placedAt")
    List<UUID> unpaidSince(@Param("cutoff") Instant cutoff, Pageable limit);
}
