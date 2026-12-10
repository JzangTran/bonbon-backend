package com.bonbon.backend.commerce.order.dto;

import java.util.List;
import java.util.UUID;

import com.bonbon.backend.marketplace.merchant.services.ShopCatalogService;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A shop as a place: its schedule, and the average number of orders in each hour of the day (24 values, 00:00 first, Vietnam
 * time) on a working day and on a weekend day; with how to reach it and the dishes it sells most.
 */
public record PlaceInfo(ShopCatalogService.ShopSchedule schedule, List<Double> weekday, List<Double> weekend,
        @Schema(description = "Số điện thoại của quán, nếu có.") String phone,
        @Schema(description = "Trang web hoặc trang mạng xã hội của quán, nếu có.") String website,
        @Schema(description = "Vị trí của quán.") Double lat,
        Double lng,
        @Schema(description = "Tối đa 5 món bán chạy nhất 90 ngày qua (theo số phần đã giao), còn bán; khi chưa có đơn là các món đầu thực đơn.") List<FeaturedDish> featured) {

    @Schema(name = "FeaturedDish")
    public record FeaturedDish(UUID id, String name, String photoUrl) {
    }
}
