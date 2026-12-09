package com.bonbon.backend.commerce.grouporder.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.bonbon.backend.commerce.order.dto.OrderViews;
import io.swagger.v3.oas.annotations.media.Schema;

/** What the group cart shows its members. */
public final class GroupCartViews {

    private GroupCartViews() {
    }

    @Schema(name = "GroupCartCreated")
    public record Created(UUID id, String code, @Schema(description = "Đường dẫn mời bạn bè vào giỏ.") String joinUrl) {
    }

    @Schema(name = "GroupCart", description = "`status`: `OPEN` đang chọn món, `LOCKED` đã chốt, `PLACED` đã đặt (có `orderId`), `CANCELLED`, `EXPIRED`. `code` chỉ người tạo thấy.")
    public record Cart(UUID id, String status, String code, Shop shop, UUID hostId, boolean host, Instant closesAt, UUID orderId,
            List<Member> members, List<Item> items, int itemsTotal, Integer minOrderValue, Integer freeDeliveryThreshold, int deliveryFee,
            @Schema(description = "Từ số người này app nhắc nên đặt trước cho quán kịp; chỉ là gợi ý.") int crowdedFrom,
            @Schema(description = "Có dòng món không còn bán: phải xoá trước khi đặt.") boolean hasProblems) {
    }

    @Schema(name = "GroupCartShop")
    public record Shop(UUID id, String name, boolean open) {
    }

    @Schema(name = "GroupCartMember")
    public record Member(UUID customerId, String name, boolean host, int itemsTotal) {
    }

    @Schema(name = "GroupCartItem", description = "`unitPrice` là giá hiện tại của món kèm lựa chọn; `available` là `false` khi món hoặc lựa chọn không còn bán.")
    public record Item(UUID id, UUID memberId, UUID menuItemId, String name, int quantity, int unitPrice, int lineTotal, String note,
            List<OrderViews.Option> options, boolean available) {
    }

    @Schema(name = "GroupCartSummary", description = "Một giỏ nhóm trong danh sách của tôi.")
    public record Summary(UUID id, String status, String shopName, boolean host, int memberCount, Instant closesAt, UUID orderId) {
    }
}
