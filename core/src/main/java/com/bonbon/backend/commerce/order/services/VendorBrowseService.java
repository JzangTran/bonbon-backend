package com.bonbon.backend.commerce.order.services;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.bonbon.backend.marketplace.category.services.CategoryService;
import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.marketplace.merchant.services.ShopCatalogService;
import com.bonbon.backend.commerce.order.dto.PlaceInfo;
import com.bonbon.backend.commerce.order.dto.VendorPage;
import com.bonbon.backend.commerce.order.repository.OrderRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** Public browsing of shops (browse-vendors-in-area.md, view-vendor-menu.md). */
@Service
public class VendorBrowseService {

    static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_QUERY_LENGTH = 100;
    private static final int BUSY_WEEKS = 8;
    private static final int FEATURED_DAYS = 90;
    private static final int FEATURED_MAX = 5;

    private final ShopCatalogService shops;
    private final CategoryService categories;
    private final OrderRepository orders;

    VendorBrowseService(ShopCatalogService shops, CategoryService categories, OrderRepository orders) {
        this.shops = shops;
        this.orders = orders;
        this.categories = categories;
    }

    /** Shops whose own radius covers the point: open first, nearest first, one page at a time. */
    public VendorPage inArea(double lat, double lng, String query, UUID categoryId, String sort, int page, int size) {
        requirePosition(lat, lng);
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_PAGE", "Trang hoặc kích thước trang không hợp lệ.");
        }
        if (query != null && query.length() > MAX_QUERY_LENGTH) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_QUERY", "Từ khoá tìm kiếm quá dài.");
        }
        Set<UUID> categoryIds = categoryId == null ? null : categories.subtreeIds(categoryId);
        List<ShopCatalogService.Shop> all = shops.shopsInArea(lat, lng, query, categoryIds);
        if ("name".equals(sort)) {
            all = all.stream().sorted(java.util.Comparator.comparing(ShopCatalogService.Shop::name, String.CASE_INSENSITIVE_ORDER)).toList();
        } else if (sort != null && !sort.isBlank() && !"distance".equals(sort)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_SORT", "Cách sắp xếp không hợp lệ.");
        }
        int from = Math.min(page * size, all.size());
        int to = Math.min(from + size, all.size());
        return new VendorPage(all.subList(from, to), page, size, all.size());
    }

    public PlaceInfo placeInfo(UUID shopId) {
        ShopCatalogService.ShopSchedule schedule = shops.schedule(shopId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "VENDOR_NOT_FOUND", "Không tìm thấy quán."));
        double[] weekday = new double[24];
        double[] weekend = new double[24];
        for (Object[] row : orders.countByDayAndHour(shopId, Instant.now().minus(Duration.ofDays(BUSY_WEEKS * 7L)))) {
            double[] day = ((Number) row[0]).intValue() >= 6 ? weekend : weekday;
            day[((Number) row[1]).intValue()] += ((Number) row[2]).doubleValue();
        }
        ShopCatalogService.ShopContact contact = shops.contact(shopId).orElse(new ShopCatalogService.ShopContact(null, null, null, null));
        return new PlaceInfo(schedule, average(weekday, 5 * BUSY_WEEKS), average(weekend, 2 * BUSY_WEEKS), contact.phone(), contact.website(),
                contact.lat(), contact.lng(), featured(shopId));
    }

    /** Up to five dishes still on sale, best sellers of the last 90 days first, then the menu's own order. */
    private List<PlaceInfo.FeaturedDish> featured(UUID shopId) {
        List<ShopCatalogService.Item> items = shops.menu(shopId, null, null).map(m -> m.sections().stream().flatMap(s -> s.items().stream()).toList())
                .orElse(List.of());
        java.util.Map<UUID, ShopCatalogService.Item> byId = new java.util.LinkedHashMap<>();
        items.stream().filter(i -> !i.soldOut()).forEach(i -> byId.putIfAbsent(i.id(), i));
        java.util.LinkedHashSet<UUID> order = new java.util.LinkedHashSet<>();
        orders.topDishes(shopId, Instant.now().minus(Duration.ofDays(FEATURED_DAYS))).stream().filter(byId::containsKey).forEach(order::add);
        if (order.isEmpty()) {
            order.addAll(byId.keySet());
        }
        return order.stream().limit(FEATURED_MAX).map(byId::get).map(i -> new PlaceInfo.FeaturedDish(i.id(), i.name(), i.photoUrl())).toList();
    }

    private static List<Double> average(double[] hours, int days) {
        return Arrays.stream(hours).map(count -> Math.round(count / days * 100) / 100.0).boxed().toList();
    }

    public ShopCatalogService.ShopMenu menu(UUID shopId, Double lat, Double lng) {
        if ((lat == null) != (lng == null)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_POSITION", "Cần cả vĩ độ và kinh độ.");
        }
        if (lat != null) {
            requirePosition(lat, lng);
        }
        return shops.menu(shopId, lat, lng)
                .orElseThrow(() -> BusinessException.notFound("VENDOR_NOT_FOUND", "Không tìm thấy quán."));
    }

    private static void requirePosition(double lat, double lng) {
        if (Double.isNaN(lat) || Double.isNaN(lng) || lat < -90 || lat > 90 || lng < -180 || lng > 180) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_POSITION", "Toạ độ không hợp lệ.");
        }
    }
}
