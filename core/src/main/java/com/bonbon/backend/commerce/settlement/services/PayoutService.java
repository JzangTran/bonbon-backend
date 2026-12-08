package com.bonbon.backend.commerce.settlement.services;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import com.bonbon.backend.commerce.settlement.dto.PayoutViews;
import com.bonbon.backend.commerce.settlement.dto.SettlementRequests;
import com.bonbon.backend.marketplace.merchant.services.ShopNamesService;
import com.bonbon.backend.marketplace.merchant.services.ShopOrderingService;
import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.security.CurrentPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * How a shop gets its money out of Bonbon. Bonbon holds what customers paid; once an order is done and its complaint window has passed
 * the earning is payable. The shop asks for a payout when it wants one, or lets Bonbon ask every day or every week; an admin sends the
 * bank transfer and records it, which posts the PAYOUT ledger entry. A shop never has two open requests, and the sum of its open requests
 * never exceeds what is payable.
 */
@Service
public class PayoutService {

    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final int MAX_PAGE_SIZE = 100;

    private final JdbcClient jdbc;
    private final SettlementService settlement;
    private final ShopOrderingService shops;
    private final ShopNamesService names;
    private final Clock clock;

    PayoutService(JdbcClient jdbc, SettlementService settlement, ShopOrderingService shops, ShopNamesService names, Clock clock) {
        this.jdbc = jdbc;
        this.settlement = settlement;
        this.shops = shops;
        this.names = names;
        this.clock = clock;
    }

    // --- the shop

    @Transactional(readOnly = true)
    public PayoutViews.Settings settings(CurrentPrincipal caller) {
        UUID vendor = vendorOf(caller);
        return new PayoutViews.Settings(modeOf(vendor), accountOf(vendor));
    }

    @Transactional
    public PayoutViews.Settings setMode(CurrentPrincipal caller, String mode) {
        UUID vendor = vendorOf(caller);
        jdbc.sql("""
                insert into payments.payout_settings (vendor_id, mode) values (:v, :m)
                on conflict (vendor_id) do update set mode = excluded.mode, updated_at = now()""")
                .param("v", vendor).param("m", mode).update();
        return new PayoutViews.Settings(mode, accountOf(vendor));
    }

    /** The shop asks for {@code amount} (all that is payable when null). */
    @Transactional
    public PayoutViews.Item request(CurrentPrincipal caller, Long amount) {
        UUID vendor = vendorOf(caller);
        return create(vendor, amount, "REQUEST", true);
    }

    @Transactional(readOnly = true)
    public PayoutViews.ItemPage mine(CurrentPrincipal caller, int page, int size) {
        checkPage(page, size);
        UUID vendor = vendorOf(caller);
        long total = jdbc.sql("select count(*) from payments.payout_requests where vendor_id = :v").param("v", vendor).query(Long.class).single();
        List<PayoutViews.Item> items = jdbc.sql("""
                select id, amount, status, source, requested_at, paid_at, bank_reference from payments.payout_requests
                where vendor_id = :v order by requested_at desc, id limit :l offset :o""")
                .param("v", vendor).param("l", size).param("o", (long) page * size)
                .query((rs, n) -> new PayoutViews.Item(rs.getObject("id", UUID.class), rs.getInt("amount"), rs.getString("status"), rs.getString("source"),
                        rs.getTimestamp("requested_at").toInstant(), instant(rs.getTimestamp("paid_at")), rs.getString("bank_reference")))
                .list();
        return new PayoutViews.ItemPage(items, page, size, total);
    }

    @Transactional
    public void cancel(CurrentPrincipal caller, UUID requestId) {
        UUID vendor = vendorOf(caller);
        int changed = jdbc.sql("update payments.payout_requests set status = 'CANCELLED' where id = :id and vendor_id = :v and status = 'REQUESTED'")
                .param("id", requestId).param("v", vendor).update();
        if (changed == 0) {
            boolean exists = jdbc.sql("select count(*) from payments.payout_requests where id = :id and vendor_id = :v").param("id", requestId)
                    .param("v", vendor).query(Long.class).single() > 0;
            throw exists ? BusinessException.conflict("PAYOUT_NOT_OPEN", "Yêu cầu này đã được xử lý hoặc đã huỷ.")
                    : BusinessException.notFound("PAYOUT_NOT_FOUND", "Không tìm thấy yêu cầu rút tiền.");
        }
    }

    // --- the schedule

    /**
     * Asks for the whole payable amount of every shop on a daily schedule, and on Mondays of every shop on a weekly one. A shop with an
     * open request, nothing payable or no receiving account is skipped. Returns how many requests were made.
     */
    @Transactional
    public int runScheduled(Instant now) {
        boolean monday = now.atZone(VIETNAM).getDayOfWeek() == DayOfWeek.MONDAY;
        List<UUID> due = jdbc.sql("select vendor_id from payments.payout_settings where mode = 'DAILY' or (mode = 'WEEKLY' and :monday)")
                .param("monday", monday).query(UUID.class).list();
        int made = 0;
        for (UUID vendor : due) {
            try {
                create(vendor, null, "SCHEDULE", false);
                made++;
            } catch (BusinessException e) {
                // nothing payable, an open request, or no account: skip this shop today
            }
        }
        return made;
    }

    // --- the admin

    @Transactional(readOnly = true)
    public PayoutViews.QueuePage queue(String status, int page, int size) {
        checkPage(page, size);
        String filter = status == null || status.equals("ALL") ? null : status;
        long total = jdbc.sql("select count(*) from payments.payout_requests where (:s::text is null or status = :s)").param("s", filter).query(Long.class).single();
        List<Object[]> rows = jdbc.sql("""
                select id, vendor_id, amount, status, source, requested_at, paid_at, bank_reference from payments.payout_requests
                where (:s::text is null or status = :s) order by requested_at, id limit :l offset :o""")
                .param("s", filter).param("l", size).param("o", (long) page * size)
                .query((rs, n) -> new Object[] {rs.getObject("id", UUID.class), rs.getObject("vendor_id", UUID.class), rs.getInt("amount"), rs.getString("status"),
                        rs.getString("source"), rs.getTimestamp("requested_at").toInstant(), instant(rs.getTimestamp("paid_at")), rs.getString("bank_reference")})
                .list();
        var shopNames = names.names(rows.stream().map(r -> (UUID) r[1]).distinct().toList());
        List<PayoutViews.QueueRow> items = rows.stream().map(r -> new PayoutViews.QueueRow((UUID) r[0], (UUID) r[1], shopNames.getOrDefault((UUID) r[1], "(đã xoá)"),
                (Integer) r[2], (String) r[3], (String) r[4], (Instant) r[5], (Instant) r[6], (String) r[7], accountOf((UUID) r[1]))).toList();
        return new PayoutViews.QueuePage(items, page, size, total);
    }

    /** The admin sent the transfer: posts the PAYOUT entry (idempotent per request) and closes the request. */
    @Transactional
    public PayoutViews.QueueRow pay(CurrentPrincipal admin, UUID requestId, String bankReference) {
        var row = jdbc.sql("select vendor_id, amount, status from payments.payout_requests where id = :id for update").param("id", requestId)
                .query((rs, n) -> new Object[] {rs.getObject("vendor_id", UUID.class), rs.getInt("amount"), rs.getString("status")}).optional()
                .orElseThrow(() -> BusinessException.notFound("PAYOUT_NOT_FOUND", "Không tìm thấy yêu cầu rút tiền."));
        if (!"REQUESTED".equals(row[2])) {
            throw BusinessException.conflict("PAYOUT_NOT_OPEN", "Yêu cầu này đã được xử lý hoặc đã huỷ.");
        }
        UUID vendor = (UUID) row[0];
        // The request itself is not payable money any more once the entry is posted, so its amount must still fit the payable figure.
        SettlementService.Recorded recorded = settlement.record(admin, vendor, "payout-" + requestId,
                new SettlementRequests.Entry("PAYOUT", ((Integer) row[1]).longValue(), bankReference.strip(), "Rút tiền theo yêu cầu"));
        jdbc.sql("""
                update payments.payout_requests set status = 'PAID', paid_at = :at, bank_reference = :ref, ledger_entry_id = :e where id = :id""")
                .param("at", Timestamp.from(clock.instant())).param("ref", bankReference.strip()).param("e", recorded.entry().id()).param("id", requestId).update();
        return queue("ALL", 0, MAX_PAGE_SIZE).items().stream().filter(r -> r.id().equals(requestId)).findFirst().orElseThrow();
    }

    // --- internals

    private PayoutViews.Item create(UUID vendor, Long amount, String source, boolean strict) {
        jdbc.sql("select pg_advisory_xact_lock(hashtextextended(:v, 1))").param("v", vendor.toString()).query().singleRow();
        if (accountOf(vendor) == null) {
            throw BusinessException.conflict("NO_RECEIVING_ACCOUNT", "Hãy nhập tài khoản ngân hàng nhận tiền trong thông tin cửa hàng trước.");
        }
        boolean open = jdbc.sql("select count(*) from payments.payout_requests where vendor_id = :v and status = 'REQUESTED'").param("v", vendor)
                .query(Long.class).single() > 0;
        if (open) {
            throw BusinessException.conflict("PAYOUT_ALREADY_REQUESTED", "Quán đang có một yêu cầu rút tiền chờ xử lý.");
        }
        long payable = settlement.payable(vendor);
        long wanted = amount == null ? payable : amount;
        if (wanted <= 0 || wanted > payable || wanted > Integer.MAX_VALUE) {
            throw BusinessException.conflict("PAYOUT_EXCEEDS_PAYABLE", "Số tiền vượt quá số có thể rút.").withProperty("payable", payable);
        }
        UUID id = jdbc.sql("insert into payments.payout_requests (vendor_id, amount, source, requested_at) values (:v, :a, :s, :at) returning id")
                .param("v", vendor).param("a", (int) wanted).param("s", source).param("at", Timestamp.from(clock.instant())).query(UUID.class).single();
        return new PayoutViews.Item(id, (int) wanted, "REQUESTED", source, clock.instant(), null, null);
    }

    private String modeOf(UUID vendor) {
        return jdbc.sql("select mode from payments.payout_settings where vendor_id = :v").param("v", vendor).query(String.class).optional().orElse("ON_REQUEST");
    }

    private PayoutViews.Account accountOf(UUID vendor) {
        return shops.receivingAccount(vendor).map(a -> new PayoutViews.Account(a.bankName(), a.accountNumber(), a.holderName())).orElse(null);
    }

    private UUID vendorOf(CurrentPrincipal caller) {
        return shops.operatingVendorOwnedBy(caller.id()).orElseThrow(() -> new BusinessException(HttpStatus.CONFLICT, "SHOP_NOT_APPROVED",
                "Bạn chưa có cửa hàng được duyệt."));
    }

    private static void checkPage(int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_PAGE", "Trang hoặc kích thước trang không hợp lệ.");
        }
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
