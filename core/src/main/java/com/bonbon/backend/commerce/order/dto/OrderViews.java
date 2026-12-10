package com.bonbon.backend.commerce.order.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.bonbon.backend.commerce.order.models.OrderStatus;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

/** What a customer sees of an order: the snapshot taken when it was placed, plus its timeline. */
public final class OrderViews {

    private OrderViews() {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "OrderDetail")
    public record Detail(
            UUID id,
            long number,
            OrderStatus status,
            String paymentMethod,
            String paymentStatus,
            Shop shop,
            Delivery delivery,
            List<Line> items,
            Totals totals,
            Instant placedAt,
            List<Step> timeline,
            @Schema(description = "Thông tin chuyển khoản của đơn `PENDING_PAYMENT`; vắng mặt ở các đơn khác.") Payment payment,
            @Schema(description = "Hoàn tiền của đơn online đã thanh toán rồi bị huỷ hoặc từ chối; vắng mặt ở các đơn khác.") Refund refund,
            @Schema(description = "Đánh giá của khách cho đơn này; vắng mặt khi chưa đánh giá.") Reviewed review,
            @Schema(description = "Chỉ khi người xem là quán: hạn quán phải trả lời đơn mới; đếm ngược khi đơn còn mới.") Instant responseDeadline,
            @Schema(description = "Chỉ khi người xem là quán: hạn giao đơn cho khách, từ lúc nhận đơn đến lúc rời bếp.") Instant handoverDeadline,
            @Schema(description = "Chỉ khi người xem là quán: điện thoại và địa chỉ của khách đã bị che vì đơn đã xong và hết thời hạn khiếu nại.") Boolean contactMasked,
            @Schema(description = "Chỉ khi đơn đang giao: giờ dự kiến tới, đã trễ chưa, sự cố quán báo gần nhất, và khách có được huỷ không.") DeliveryWatch deliveryWatch,
            @Schema(description = "Chỉ ở đơn nhóm.") Group group) {
    }

    @Schema(name = "OrderGroup", description = "Đơn đặt từ giỏ nhóm. `host` là người đặt và trả tiền; thành viên khác chỉ xem (`readOnly`), không huỷ hay xác nhận được.")
    public record Group(UUID cartId, int memberCount, boolean host, boolean readOnly) {
    }

    @Schema(name = "OrderSplit", description = "Mỗi người trong đơn nhóm nợ bao nhiêu. Chỉ để tham khảo: người đặt trả cả đơn và đòi lại ngoài ứng dụng.")
    public record Split(int grandTotal, List<Share> shares) {
    }

    @Schema(name = "OrderSplitShare", description = "`itemsTotal` là tiền món của người đó; `discount` và `deliveryFee` là phần của họ trong giảm giá và phí giao (chia theo tỷ lệ tiền món); `total` = `itemsTotal` - `discount` + `deliveryFee`.")
    public record Share(UUID customerId, String name, boolean host, int itemsTotal, int discount, int deliveryFee, int total) {
    }

    @Schema(name = "OrderDeliveryIncident", description = "Sự cố quán báo gần nhất khi đang giao.")
    public record DeliveryIncident(
            @Schema(description = "`VEHICLE` xe hỏng, `ACCIDENT` tai nạn, `TRAFFIC` kẹt đường, `WEATHER` thời tiết, `LOST` lạc đường hoặc không tìm thấy địa chỉ, `OTHER` khác.") String reason,
            String note, int delayMinutes, Instant reportedAt) {
    }

    @Schema(name = "OrderDeliveryWatch", description = "Tình hình đơn đang giao.")
    public record DeliveryWatch(
            @Schema(description = "Vắng mặt khi quán chưa báo sự cố.") DeliveryIncident incident,
            @Schema(description = "Giờ dự kiến tới: thời gian giao thường lệ trong khu, hoặc theo sự cố quán báo gần nhất.") Instant expectedBy,
            @Schema(description = "Đã quá giờ dự kiến.") boolean late,
            @Schema(description = "Khách được huỷ miễn phí (đơn trễ hoặc quán đã báo sự cố); tiền đã trả online được hoàn đủ.") boolean customerMayCancel,
            @Schema(description = "Chỉ khi đơn đi trong chuyến giao ghép: đây là điểm dừng thứ mấy.") Integer runStop,
            @Schema(description = "Chỉ khi đơn đi trong chuyến giao ghép: chuyến có bao nhiêu đơn.") Integer runSize) {

        public static DeliveryWatch of(com.bonbon.backend.commerce.order.services.DeliveryProblemService.Watch w) {
            if (w == null) {
                return null;
            }
            var i = w.incident();
            return new DeliveryWatch(i == null ? null : new DeliveryIncident(i.reason(), i.note(), i.delayMinutes(), i.reportedAt()),
                    w.expectedBy(), w.late(), w.customerMayCancel(), w.runStop(), w.runSize());
        }
    }

    /**
     * Where the customer's money stands after a paid online order fell through. {@code status}: REQUESTED or PROCESSING
     * (on its way), NEEDS_DESTINATION (send the refund account with {@code PUT /api/orders/{id}/refund-destination}),
     * COMPLETED. {@code mode}: MANUAL (bank transfer by an admin).
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "OrderRefund")
    public record Refund(String status, String mode, int amount, boolean needsDestination,
            @Schema(description = "Lý do chuyển khoản trước đó không thành công; khách cần nhập tài khoản khác.") String failureReason,
            @Schema(description = "4 số cuối tài khoản nhận hoàn tiền đã nhập.") String destinationLast4) {
    }

    /**
     * What a banking app needs to pay a not-yet-paid {@code ONLINE} order: Bonbon's account, the amount and the transfer content that
     * matches the money to the order. {@code qrPayload} is the VietQR code to draw; scanning it fills in all of it. {@code attemptStatus}
     * is PENDING (waiting for the money), FAILED or EXPIRED. Only the order status says whether the money arrived.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "OrderPayment")
    public record Payment(
            @Schema(description = "Số lần mở thanh toán, bắt đầu từ 1.") int attempt,
            String attemptStatus,
            String bankName, String bankBin, String accountNumber, String accountName, int amount,
            @Schema(description = "Nội dung chuyển khoản phải giữ nguyên để hệ thống nhận ra đơn.") String message,
            @Schema(description = "Chuỗi VietQR để vẽ mã QR.") String qrPayload,
            @Schema(description = "Hạn thanh toán; quá hạn đơn tự huỷ.") Instant expiresAt) {
    }

    /** Just enough for an order screen to show "đã đánh giá"; the review itself is read from its own endpoint. */
    @Schema(name = "OrderReviewed")
    public record Reviewed(UUID id, int rating, boolean hidden) {
    }

    @Schema(name = "OrderShop")
    public record Shop(UUID id, String name) {
    }

    @Schema(name = "OrderDelivery")
    public record Delivery(String name, String phone, String address, String note) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "OrderLine")
    public record Line(
            @Schema(description = "Id của dòng trong đơn; dùng khi báo vấn đề với món này (`orderItemId`).") UUID id,
            UUID menuItemId, String name, int quantity, int unitPrice, int lineTotal, String note, List<Option> options,
            @Schema(description = "Chỉ ở đơn nhóm: tên ngắn của người đã chọn món này.") String orderedBy) {
    }

    @Schema(name = "OrderLineOption")
    public record Option(String group, String name, int priceDelta) {
    }

    @Schema(name = "OrderTotals")
    public record Totals(int itemsTotal, int discount, int deliveryFee, int grandTotal) {
    }

    /** {@code by} is CUSTOMER, SHOP, SYSTEM or ADMIN: the shop's own staff are never named to the customer. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "OrderStep")
    public record Step(OrderStatus from, OrderStatus to, String by, String reason, Instant at) {
    }

    /**
     * One row of an order list, the same for every caller; what is filled depends on who asks. A customer gets {@code shopName} and the
     * payment fields; a shop gets {@code customerName} and the deadlines. {@code paymentMethod}: COD or ONLINE (bank transfer to Bonbon);
     * {@code paymentStatus}: PENDING or PAID.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "OrderSummary")
    public record Summary(UUID id, long number, OrderStatus status,
            @Schema(description = "Tên quán; có khi người xem là khách.") String shopName,
            int grandTotal, int itemCount, String itemsPreview, Instant placedAt, String paymentMethod, String paymentStatus,
            @Schema(description = "Tên khách; có khi người xem là quán.") String customerName,
            @Schema(description = "Chỉ khi người xem là quán: hạn quán phải trả lời đơn mới.") Instant responseDeadline,
            @Schema(description = "Chỉ khi người xem là quán: hạn giao đơn cho khách.") Instant handoverDeadline,
            @Schema(description = "Chỉ ở đơn nhóm: số người đã chọn món trong đơn.") Integer groupSize) {
    }

    @Schema(name = "OrderPage")
    public record Page(List<Summary> items, int page, int size, long total) {
    }

    @Schema(name = "OrderMapPoint", description = "Một điểm trên bản đồ (WGS84).")
    public record MapPoint(double lat, double lng) {
    }

    @Schema(name = "OrderDeliveryRoute", description = "Đường từ quán tới chỗ khách để quán đi giao.")
    public record DeliveryRoute(
            @Schema(description = "Vị trí quán; vắng mặt khi quán chưa có toạ độ.") MapPoint shop,
            @Schema(description = "Vị trí giao hàng khách đã chọn khi đặt.") MapPoint customer,
            @Schema(description = "Quãng đường theo đường bộ (km); vắng mặt khi dịch vụ tính đường không phản hồi.") Double distanceKm,
            @Schema(description = "Thời gian đi ước tính (phút); vắng mặt khi dịch vụ tính đường không phản hồi.") Double durationMinutes,
            @Schema(description = "Các điểm của tuyến đường theo thứ tự từ quán tới khách, để vẽ lên bản đồ; rỗng khi không tính được đường.") List<MapPoint> path) {
    }

    @Schema(name = "OrderCourierPosition", description = "Vị trí người đi giao gửi lên gần nhất.")
    public record CourierPosition(double lat, double lng,
            @Schema(description = "Lúc điện thoại gửi vị trí này; quá một phút thì nên báo khách là chưa nhận được vị trí mới.") Instant at) {
    }

    @Schema(name = "OrderCourierTrack", description = "Bản đồ theo dõi đơn đang giao, cho khách.")
    public record CourierTrack(
            @Schema(description = "Người đi giao đang ở đâu; vắng mặt khi chưa nhận được vị trí nào (hoặc vị trí đã cũ hơn 2 phút).") CourierPosition courier,
            @Schema(description = "Vị trí quán; vắng mặt khi quán chưa có toạ độ.") MapPoint shop,
            @Schema(description = "Vị trí giao hàng khách đã chọn khi đặt.") MapPoint destination,
            @Schema(description = "Quãng đường còn lại theo đường bộ (km), từ người giao, hoặc từ quán khi chưa có vị trí; vắng mặt khi không tính được đường.") Double distanceKm,
            @Schema(description = "Thời gian còn lại ước tính (phút); vắng mặt khi không tính được đường.") Double durationMinutes,
            @Schema(description = "Phần đường còn lại, từ người giao (hoặc quán) tới khách, để vẽ lên bản đồ; rỗng khi không tính được đường.") List<MapPoint> path) {
    }
}
