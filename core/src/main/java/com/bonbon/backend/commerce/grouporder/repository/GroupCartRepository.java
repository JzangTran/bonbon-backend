package com.bonbon.backend.commerce.grouporder.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL of the group cart: it is small and flat, so plain records instead of JPA graphs. */
@Repository
public class GroupCartRepository {

    public record Cart(UUID id, UUID hostId, UUID vendorId, String vendorName, String code, String status, Instant closesAt, UUID orderId,
            Instant lastActivityAt) {
    }

    public record Member(UUID customerId, String name) {
    }

    public record ItemRow(UUID id, UUID memberId, UUID menuItemId, int quantity, List<UUID> optionIds, String note) {
    }

    private static final String CART = "select id, host_id, vendor_id, vendor_name, code, status, closes_at, order_id, last_activity_at from grouporder.carts ";

    private final JdbcClient jdbc;

    GroupCartRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static Cart cart(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new Cart(rs.getObject("id", UUID.class), rs.getObject("host_id", UUID.class), rs.getObject("vendor_id", UUID.class),
                rs.getString("vendor_name"), rs.getString("code"), rs.getString("status"), instant(rs, "closes_at"),
                rs.getObject("order_id", UUID.class), instant(rs, "last_activity_at"));
    }

    private static Instant instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        var t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    public void insert(Cart c, Instant now) {
        jdbc.sql("insert into grouporder.carts (id, host_id, vendor_id, vendor_name, code, status, closes_at, last_activity_at, created_at) "
                + "values (:id, :host, :vendor, :vname, :code, 'OPEN', :closes, :now, :now)")
                .param("id", c.id()).param("host", c.hostId()).param("vendor", c.vendorId()).param("vname", c.vendorName())
                .param("code", c.code()).param("closes", c.closesAt() == null ? null : java.sql.Timestamp.from(c.closesAt()))
                .param("now", java.sql.Timestamp.from(now)).update();
    }

    public Optional<Cart> find(UUID id) {
        return jdbc.sql(CART + "where id = :id").param("id", id).query(GroupCartRepository::cart).optional();
    }

    /** Locks the row for the rest of the transaction: concurrent changes to one cart queue up. */
    public Optional<Cart> findForUpdate(UUID id) {
        return jdbc.sql(CART + "where id = :id for update").param("id", id).query(GroupCartRepository::cart).optional();
    }

    public Optional<Cart> findByCode(String code) {
        return jdbc.sql(CART + "where code = :code").param("code", code).query(GroupCartRepository::cart).optional();
    }

    public boolean codeTaken(String code) {
        return jdbc.sql("select count(*) from grouporder.carts where code = :c").param("c", code).query(Integer.class).single() > 0;
    }

    public void setCode(UUID id, String code) {
        jdbc.sql("update grouporder.carts set code = :c where id = :id").param("c", code).param("id", id).update();
    }

    public void setStatus(UUID id, String status, Instant now) {
        jdbc.sql("update grouporder.carts set status = :s, last_activity_at = :now where id = :id").param("s", status)
                .param("now", java.sql.Timestamp.from(now)).param("id", id).update();
    }

    public void setClosesAt(UUID id, Instant closesAt, Instant now) {
        jdbc.sql("update grouporder.carts set closes_at = :c, last_activity_at = :now where id = :id")
                .param("c", closesAt == null ? null : java.sql.Timestamp.from(closesAt)).param("now", java.sql.Timestamp.from(now)).param("id", id).update();
    }

    public void markPlaced(UUID id, UUID orderId, Instant now) {
        jdbc.sql("update grouporder.carts set status = 'PLACED', order_id = :o, last_activity_at = :now where id = :id")
                .param("o", orderId).param("now", java.sql.Timestamp.from(now)).param("id", id).update();
    }

    public void touch(UUID id, Instant now) {
        jdbc.sql("update grouporder.carts set last_activity_at = :now where id = :id").param("now", java.sql.Timestamp.from(now)).param("id", id).update();
    }

    public int openCartsHostedBy(UUID customerId) {
        return jdbc.sql("select count(*) from grouporder.carts where host_id = :c and status in ('OPEN', 'LOCKED')").param("c", customerId)
                .query(Integer.class).single();
    }

    public int openCartsJoinedBy(UUID customerId) {
        return jdbc.sql("select count(*) from grouporder.members m join grouporder.carts c on c.id = m.cart_id "
                + "where m.customer_id = :c and c.host_id <> :c and c.status in ('OPEN', 'LOCKED')").param("c", customerId).query(Integer.class).single();
    }

    /** The caller's carts, newest first: open ones and the last few that ended. */
    public List<Cart> mine(UUID customerId) {
        return jdbc.sql(CART + "where id in (select cart_id from grouporder.members where customer_id = :c) order by created_at desc limit 30")
                .param("c", customerId).query(GroupCartRepository::cart).list();
    }

    // --- members

    public void addMember(UUID cartId, UUID customerId, String name, Instant now) {
        jdbc.sql("insert into grouporder.members (cart_id, customer_id, display_name, joined_at) values (:cart, :c, :n, :now) on conflict do nothing")
                .param("cart", cartId).param("c", customerId).param("n", name).param("now", java.sql.Timestamp.from(now)).update();
    }

    public List<Member> members(UUID cartId) {
        return jdbc.sql("select customer_id, display_name from grouporder.members where cart_id = :c order by joined_at")
                .param("c", cartId).query((rs, n) -> new Member(rs.getObject("customer_id", UUID.class), rs.getString("display_name"))).list();
    }

    public boolean isMember(UUID cartId, UUID customerId) {
        return jdbc.sql("select count(*) from grouporder.members where cart_id = :c and customer_id = :m").param("c", cartId).param("m", customerId)
                .query(Integer.class).single() > 0;
    }

    /** Removes the person and, by id, their lines. */
    public void removeMember(UUID cartId, UUID customerId) {
        jdbc.sql("delete from grouporder.items where cart_id = :c and member_id = :m").param("c", cartId).param("m", customerId).update();
        jdbc.sql("delete from grouporder.members where cart_id = :c and customer_id = :m").param("c", cartId).param("m", customerId).update();
    }

    // --- items

    public List<ItemRow> items(UUID cartId) {
        return jdbc.sql("select id, member_id, menu_item_id, quantity, option_ids, note from grouporder.items where cart_id = :c order by created_at, id")
                .param("c", cartId).query((rs, n) -> new ItemRow(rs.getObject("id", UUID.class), rs.getObject("member_id", UUID.class),
                        rs.getObject("menu_item_id", UUID.class), rs.getInt("quantity"), ids(rs.getArray("option_ids")), rs.getString("note"))).list();
    }

    private static List<UUID> ids(java.sql.Array array) throws java.sql.SQLException {
        if (array == null) {
            return List.of();
        }
        Object[] values = (Object[]) array.getArray();
        return java.util.Arrays.stream(values).map(v -> (UUID) v).toList();
    }

    public Optional<ItemRow> item(UUID cartId, UUID itemId) {
        return items(cartId).stream().filter(i -> i.id().equals(itemId)).findFirst();
    }

    public int countItemsOf(UUID cartId, UUID memberId) {
        return jdbc.sql("select count(*) from grouporder.items where cart_id = :c and member_id = :m").param("c", cartId).param("m", memberId)
                .query(Integer.class).single();
    }

    public void insertItem(UUID id, UUID cartId, UUID memberId, UUID menuItemId, int quantity, List<UUID> optionIds, String note, Instant now) {
        jdbc.sql("insert into grouporder.items (id, cart_id, member_id, menu_item_id, quantity, option_ids, note, created_at) "
                + "values (:id, :cart, :m, :dish, :q, :opts, :note, :now)")
                .param("id", id).param("cart", cartId).param("m", memberId).param("dish", menuItemId).param("q", quantity)
                .param("opts", optionIds.toArray(UUID[]::new)).param("note", note).param("now", java.sql.Timestamp.from(now)).update();
    }

    public void updateItem(UUID id, int quantity, List<UUID> optionIds, String note) {
        jdbc.sql("update grouporder.items set quantity = :q, option_ids = :opts, note = :note where id = :id")
                .param("q", quantity).param("opts", optionIds.toArray(UUID[]::new)).param("note", note).param("id", id).update();
    }

    public void deleteItem(UUID id) {
        jdbc.sql("delete from grouporder.items where id = :id").param("id", id).update();
    }

    // --- jobs

    public List<UUID> dueToLock(Instant now) {
        return jdbc.sql("select id from grouporder.carts where status = 'OPEN' and closes_at is not null and closes_at <= :now")
                .param("now", java.sql.Timestamp.from(now)).query(UUID.class).list();
    }

    public List<UUID> idleSince(Instant cutoff) {
        return jdbc.sql("select id from grouporder.carts where status in ('OPEN', 'LOCKED') and last_activity_at < :c")
                .param("c", java.sql.Timestamp.from(cutoff)).query(UUID.class).list();
    }
}
