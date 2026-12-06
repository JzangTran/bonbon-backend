package com.bonbon.backend.operation.platformstatistics.services;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.persistence.SqlFilter;
import com.bonbon.backend.shared.settings.SystemSettingsService;
import com.bonbon.backend.shared.storage.ObjectStorage;
import com.bonbon.backend.operation.platformstatistics.dto.MerchantViews;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Finding shops and seeing where the platform has coverage (flows/merchant-approval/view-active-merchants.md, view-area-coverage.md).
 * Read only: nothing here changes a shop. The coverage view is the answer to "which areas do we cover" now that areas are not
 * drawn by an administrator but come out of every shop's own delivery radius.
 */
@Service
public class MerchantDirectoryService {

    private static final Set<String> STATUSES = Set.of("PENDING", "APPROVED", "REJECTED", "SUSPENDED", "CLOSED");
    private static final int MAX_PAGE_SIZE = 100;

    private final JdbcClient jdbc;
    private final Clock clock;
    private final SystemSettingsService settings;
    private final ObjectStorage storage;

    MerchantDirectoryService(JdbcClient jdbc, Clock clock, SystemSettingsService settings, ObjectStorage storage) {
        this.storage = storage;
        this.jdbc = jdbc;
        this.clock = clock;
        this.settings = settings;
    }

    /** {@code status} defaults to APPROVED; {@code ALL} lists every shop that has been submitted. */
    @Transactional(readOnly = true)
    public MerchantViews.Page list(String status, String q, int page, int size) {
        return list(status, q, MerchantViews.Filter.NONE, page, size);
    }

    /** The list narrowed by {@code filter}; the derived numbers (delivered orders, active points) are filtered on as the row shows them. */
    @Transactional(readOnly = true)
    public MerchantViews.Page list(String status, String q, MerchantViews.Filter filter, int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_PAGE", "Trang hoặc kích thước trang không hợp lệ.");
        }
        String s = status == null ? "APPROVED" : status;
        if (!s.equals("ALL") && !STATUSES.contains(s)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "STATUS_FILTER_INVALID", "Bộ lọc trạng thái không hợp lệ.");
        }
        SqlFilter.range(filter.minRating(), filter.maxRating(), "điểm đánh giá");
        String sort = SqlFilter.oneOf(filter.sort(), "sort", "newest", "oldest", "rating", "orders", "points", "name");
        String order = switch (sort == null ? "newest" : sort) {
            case "oldest" -> "v.created_at asc, v.id";
            case "rating" -> "case when v.rating_count = 0 then null else v.rating_sum::numeric / v.rating_count end desc nulls last, v.rating_count desc, v.id";
            case "orders" -> "delivered desc, v.id";
            case "points" -> "points desc, v.id";
            case "name" -> "v.name collate \"C\" asc nulls last, v.id";
            default -> "v.created_at desc, v.id";
        };
        Timestamp now = Timestamp.from(clock.instant());
        SqlFilter where = new SqlFilter().and("v.status <> 'DRAFT'");
        if (!s.equals("ALL")) {
            where.and("v.status = :p", s);
        }
        where.search(q, null, "v.name", "v.ward", "v.province")
                .and("regexp_replace(unaccent(lower(coalesce(v.province, ''))), '^(thanh pho|tinh) ', '') = regexp_replace(unaccent(lower(:p)), '^(thanh pho|tinh) ', '')", filter.province())
                .and("v.rating_count > 0 and v.rating_sum::numeric / v.rating_count >= :p", filter.minRating())
                .and("v.rating_count > 0 and v.rating_sum::numeric / v.rating_count <= :p", filter.maxRating())
                .flag(filter.unrated(), "v.rating_count = 0", "v.rating_count > 0")
                .and("t.points >= :p", filter.minPoints())
                .flag(filter.restricted(), "v.performance_restricted", "not v.performance_restricted")
                .flag(filter.commissionDebt(), "v.commission_stage <> 'NONE'", "v.commission_stage = 'NONE'")
                .flag(filter.acceptingOrders(), "v.accepting_orders", "not v.accepting_orders")
                .and("t.delivered >= :p", filter.minOrders())
                .between("v.created_at", filter.createdFrom(), filter.createdTo());
        // the per-shop numbers are computed once in a lateral join, so the filter, the order and the row all read the same values
        String from = " " + """
                 from vendors v cross join lateral (
                    select (select count(*) from orders o where o.vendor_id = v.id and o.status = 'DELIVERED') as delivered,
                           (select coalesce(sum(p.points), 0) from shop_penalties p where p.vendor_id = v.id and p.status = 'ACTIVE' and p.expires_at > :now) as points) t""";
        long total = jdbc.sql("select count(*)" + from + where.sql()).params(where.params()).param("now", now).query(Long.class).single();
        List<MerchantViews.Row> items = jdbc.sql("""
                select v.id, v.name, v.logo_key, v.ward, v.province, v.status, v.delivery_radius_km, v.rating_sum, v.rating_count, v.performance_restricted, v.commission_stage, v.created_at,
                       t.delivered, t.points,
                       (select m.status from merchant_suspensions m where m.vendor_id = v.id and m.status in ('SCHEDULED', 'APPLIED') limit 1) as suspension""" + from
                + where.sql() + " order by " + order + " limit :limit offset :offset")
                .params(where.params()).param("now", now).param("limit", size).param("offset", (long) page * size)
                .query((rs, n) -> {
                    int ratings = rs.getInt("rating_count");
                    String logo = rs.getString("logo_key");
                    return new MerchantViews.Row(rs.getObject("id", UUID.class), rs.getString("name"), logo == null ? null : storage.publicUrl(logo), rs.getString("ward"), rs.getString("province"), rs.getString("status"),
                            rs.getBigDecimal("delivery_radius_km"), ratings == 0 ? null : Math.round(rs.getInt("rating_sum") * 10.0 / ratings) / 10.0, ratings,
                            rs.getLong("delivered"), rs.getInt("points"), rs.getBoolean("performance_restricted"), rs.getString("commission_stage"), rs.getString("suspension"),
                            rs.getTimestamp("created_at").toInstant(), List.of());
                }).list();
        return new MerchantViews.Page(withWeeklyDelivered(items, now), page, size, total);
    }

    /** How many weeks the trend of a row covers. */
    static final int TREND_WEEKS = 8;

    /**
     * The delivered orders of each shop on the page, week by week over the last {@link #TREND_WEEKS} weeks (oldest first), in one
     * query for the whole page. A week is seven days counted back from now, by when the order was finished.
     */
    private List<MerchantViews.Row> withWeeklyDelivered(List<MerchantViews.Row> rows, Timestamp now) {
        if (rows.isEmpty()) {
            return rows;
        }
        List<UUID> ids = rows.stream().map(MerchantViews.Row::vendorId).toList();
        Map<UUID, int[]> weeks = new HashMap<>();
        jdbc.sql("""
                select o.vendor_id, floor(extract(epoch from (cast(:now as timestamptz) - o.finished_at)) / 604800)::int as ago, count(*) as n
                  from orders o
                 where o.vendor_id in (:ids) and o.status = 'DELIVERED'
                   and o.finished_at > cast(:now as timestamptz) - make_interval(days => :days) and o.finished_at <= cast(:now as timestamptz)
                 group by 1, 2""")
                .param("now", now).param("ids", ids).param("days", TREND_WEEKS * 7)
                .query(rs -> {
                    int ago = rs.getInt("ago");
                    if (ago >= 0 && ago < TREND_WEEKS) {
                        weeks.computeIfAbsent(rs.getObject("vendor_id", UUID.class), k -> new int[TREND_WEEKS])[TREND_WEEKS - 1 - ago] = rs.getInt("n");
                    }
                });
        return rows.stream().map(r -> {
            int[] w = weeks.getOrDefault(r.vendorId(), new int[TREND_WEEKS]);
            return r.withWeekly(Arrays.stream(w).boxed().toList());
        }).toList();
    }

    /** Counts for the strip above the list, one query. */
    @Transactional(readOnly = true)
    public MerchantViews.Summary summary() {
        Timestamp now = Timestamp.from(clock.instant());
        return jdbc.sql("""
                select count(*) filter (where status = 'APPROVED') as approved,
                       count(*) filter (where status = 'APPROVED' and not accepting_orders) as not_accepting,
                       count(*) filter (where status = 'PENDING') as pending,
                       count(*) filter (where status = 'PENDING' and submitted_at < cast(:now as timestamptz) - interval '48 hours') as pending_old,
                       count(*) filter (where status = 'APPROVED' and commission_stage <> 'NONE') as debt,
                       count(*) filter (where status = 'SUSPENDED') as suspended,
                       count(*) filter (where status = 'APPROVED' and performance_restricted) as restricted,
                       count(*) filter (where status = 'APPROVED' and decided_at > cast(:now as timestamptz) - interval '30 days') as recent
                from vendors""").param("now", now)
                .query((rs, n) -> new MerchantViews.Summary(rs.getLong("approved"), rs.getLong("not_accepting"), rs.getLong("pending"), rs.getLong("pending_old"),
                        rs.getLong("debt"), rs.getLong("suspended"), rs.getLong("restricted"), rs.getLong("recent"))).single();
    }

    /** Approved shops with their position and radius; a shop whose radius is far above the norm of its province is flagged. */
    @Transactional(readOnly = true)
    public MerchantViews.Coverage coverage(String province, String ward) {
        double factor = Double.parseDouble(settings.getString("coverage.outlier_factor", "2"));
        boolean byProvince = province != null && !province.isBlank();
        boolean byWard = ward != null && !ward.isBlank();
        String where = " where v.status = 'APPROVED' and v.lat is not null and v.lng is not null and v.delivery_radius_km is not null"
                + (byProvince ? " and unaccent(lower(v.province)) = unaccent(lower(:province))" : "")
                + (byWard ? " and unaccent(lower(v.ward)) = unaccent(lower(:ward))" : "");
        JdbcClient.StatementSpec spec = jdbc.sql("""
                select v.id, v.name, v.formatted_address, v.ward, v.province, v.lat, v.lng, v.delivery_radius_km,
                       (select count(*) from orders o where o.vendor_id = v.id and o.status = 'DELIVERED') as delivered,
                       (select cast(percentile_cont(0.5) within group (order by a.delivery_radius_km) as numeric(6,2)) from vendors a
                        where a.status = 'APPROVED' and a.delivery_radius_km is not null and a.province is not distinct from v.province) as median
                from vendors v""" + where + " order by v.province, v.ward, v.name, v.id");
        if (byProvince) {
            spec = spec.param("province", province.strip());
        }
        if (byWard) {
            spec = spec.param("ward", ward.strip());
        }
        List<MerchantViews.CoverageShop> items = spec.query((rs, n) -> {
            BigDecimal radius = rs.getBigDecimal("delivery_radius_km");
            BigDecimal median = rs.getBigDecimal("median");
            boolean outlier = median != null && median.signum() > 0 && radius.doubleValue() > factor * median.doubleValue();
            return new MerchantViews.CoverageShop(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("formatted_address"), rs.getString("ward"),
                    rs.getString("province"), rs.getDouble("lat"), rs.getDouble("lng"), radius, rs.getLong("delivered"), median, outlier);
        }).list();
        return new MerchantViews.Coverage(factor, items);
    }
}
