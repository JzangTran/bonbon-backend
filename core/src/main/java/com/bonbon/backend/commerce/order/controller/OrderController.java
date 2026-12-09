package com.bonbon.backend.commerce.order.controller;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.bonbon.backend.shared.security.CurrentPrincipal;
import com.bonbon.backend.shared.web.ClientContext;
import com.bonbon.backend.commerce.order.models.OrderStatus;
import com.bonbon.backend.commerce.order.dto.MerchantOrderRequests;
import com.bonbon.backend.commerce.order.dto.OrderRequests;
import com.bonbon.backend.commerce.order.dto.OrderViews;
import com.bonbon.backend.commerce.order.services.CourierTrackingService;
import com.bonbon.backend.commerce.order.services.MerchantOrderService;
import com.bonbon.backend.commerce.order.services.OrderService;
import org.springframework.format.annotation.DateTimeFormat;
import java.time.LocalDate;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.bonbon.backend.shared.openapi.ApiError;
import com.bonbon.backend.shared.openapi.ApiTags;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.tags.Tag;

/** A customer's own orders; another customer's order id is simply not found. */
@Tag(name = ApiTags.CUSTOMER_ORDERS, description = "Đơn hàng: một tài nguyên cho mọi người dùng, phạm vi theo người gọi. Khách thấy đơn của mình (đặt, xem, huỷ, xác nhận đã nhận); quán thấy đơn của quán (xem, nhận, từ chối, chuyển bước, huỷ). Đơn của người khác là không tìm thấy.")
@RestController
@RequestMapping("/api/orders")
@Validated
class OrderController {

    private final OrderService orders;

    private final MerchantOrderService shopOrders;

    private final CourierTrackingService courier;

    OrderController(OrderService orders, MerchantOrderService shopOrders, CourierTrackingService courier) {
        this.orders = orders;
        this.shopOrders = shopOrders;
        this.courier = courier;
    }

    /** The caller works a shop (the seller role); everyone else is a customer. Both see the same resource, scoped by who they are. */
    private static boolean seller(CurrentPrincipal principal) {
        return "SELLER".equals(principal.activeRole());
    }

    /**
     * Places a cash-on-delivery order. The same {@code Idempotency-Key} always returns the same order (200 on a
     * repeat, 201 the first time), so a retry after a timeout or a double tap never creates a second one.
     */
    @Operation(operationId = "placeOrder", summary = "Đặt đơn", description = "Thanh toán khi nhận hàng (`COD`) hoặc chuyển khoản vào tài khoản của Bonbon (`ONLINE`, đơn từ 1.000 ₫ đến 50.000.000 ₫). Đơn `ONLINE` được tạo ở trạng thái `PENDING_PAYMENT` kèm `payment` (ngân hàng, số tài khoản, số tiền, nội dung chuyển khoản, `qrPayload` VietQR và `expiresAt`): khách chuyển đúng số tiền và nội dung trong thời hạn, hệ thống tự nhận tiền (SePay) rồi đơn chuyển sang `PLACED`; quá hạn đơn tự huỷ. Bonbon giữ tiền và chỉ chuyển cho quán sau khi đơn giao xong và hết thời hạn khiếu nại. Chỉ gửi lại cùng `Idempotency-Key` khi retry.")
    @ApiError(status = 404, code = "VENDOR_NOT_FOUND", when = "Quán không tồn tại hoặc chưa được duyệt.")
    @ApiError(status = 404, code = "ADDRESS_NOT_FOUND", when = "Địa chỉ không phải của khách.")
    @ApiError(status = 409, code = "SHOP_CLOSED", when = "Quán đang đóng cửa hoặc tạm ngưng nhận đơn.")
    @ApiError(status = 404, code = "VOUCHER_NOT_FOUND", when = "`voucherCode` không phải mã của quán này.")
    @ApiError(status = 409, code = "VOUCHER_NOT_ACTIVE", when = "Mã đã tắt, chưa đến ngày hoặc đã hết hạn.")
    @ApiError(status = 409, code = "VOUCHER_USED_UP", when = "Mã đã hết lượt dùng.")
    @ApiError(status = 409, code = "VOUCHER_MIN_ORDER", when = "Giá trị món chưa đạt mức tối thiểu của mã.")
    @ApiError(status = 409, code = "VOUCHER_CUSTOMER_LIMIT", when = "Khách đã dùng hết số lần cho mã này.")
    @ApiError(status = 409, code = "CANNOT_ORDER_OWN_SHOP", when = "Không đặt được từ quán của chính mình.")
    @ApiError(status = 409, code = "TOO_MANY_OPEN_ORDERS", when = "Đang có quá nhiều đơn chưa xong (mặc định 3).")
    @ApiError(status = 409, code = "OUT_OF_DELIVERY_RADIUS", when = "Địa chỉ ngoài vùng giao của quán.")
    @ApiError(status = 409, code = "ITEM_UNAVAILABLE", when = "Một món đã hết hoặc không còn bán.")
    @ApiError(status = 409, code = "OPTION_UNAVAILABLE", when = "Một lựa chọn đã hết.")
    @ApiError(status = 409, code = "INSUFFICIENT_STOCK", when = "Món không còn đủ số phần.")
    @ApiError(status = 400, code = "OPTION_COUNT_INVALID", when = "Số lựa chọn trong một nhóm ngoài min/max.")
    @ApiError(status = 400, code = "OPTION_DUPLICATED", when = "Một lựa chọn bị chọn hai lần.")
    @ApiError(status = 400, code = "OPTION_NOT_OFFERED", when = "Lựa chọn không thuộc món.")
    @ApiError(status = 400, code = "BELOW_MIN_ORDER", when = "Chưa đạt đơn tối thiểu của quán; có `minOrderValue`.")
    @ApiError(status = 400, code = "ONLINE_AMOUNT_OUT_OF_RANGE", when = "Đơn `ONLINE` có tổng ngoài khoảng 1.000 ₫ đến 50.000.000 ₫.")
    @ApiResponse(responseCode = "201", description = "Đã tạo đơn mới.", content = @Content(schema = @Schema(implementation = OrderViews.Detail.class)))
    @ApiResponse(responseCode = "200", description = "Khoá `Idempotency-Key` đã dùng: trả về đúng đơn đã tạo trước đó.", content = @Content(schema = @Schema(implementation = OrderViews.Detail.class)))
    @PreAuthorize("hasAuthority('order:create')")
    @PostMapping
    ResponseEntity<OrderViews.Detail> place(CurrentPrincipal principal,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(min = 8, max = 100) String idempotencyKey,
            @Valid @RequestBody OrderRequests.Place request, HttpServletRequest http) {
        OrderService.Placed placed = orders.place(principal, idempotencyKey, request, ClientContext.from(http),
                http.getHeader("User-Agent"));
        return ResponseEntity.status(placed.created() ? HttpStatus.CREATED : HttpStatus.OK).body(placed.order());
    }

    @Operation(operationId = "getOrderSplit", summary = "Chia tiền đơn nhóm", description = "Mỗi người trong đơn nhóm nợ bao nhiêu: tiền món của họ cộng phần giảm giá và phí giao chia theo tỷ lệ tiền món (đồng lẻ dồn vào phần lớn nhất để cộng lại đúng tổng đơn). Chỉ để tham khảo: người đặt trả cả đơn và đòi lại ngoài ứng dụng. Host và thành viên xem được.")
    @ApiError(status = 404, code = "ORDER_NOT_FOUND", when = "Đơn không tồn tại, không phải đơn nhóm, hoặc người gọi không ở trong nhóm.")
    @PreAuthorize("hasAuthority('order:create')")
    @GetMapping("/{id}/split")
    OrderViews.Split split(CurrentPrincipal principal, @PathVariable UUID id) {
        return orders.split(principal.id(), id);
    }

    /** Newest first. {@code status} may be repeated or comma separated; empty means every status. */
    @Operation(operationId = "listMyOrders", summary = "Danh sách đơn của tôi", description = "Mới nhất trước; `status` lặp lại được, bỏ trống là mọi trạng thái. Mỗi đơn có tóm tắt món.")
    @ApiError(status = 400, code = "INVALID_PAGE", when = "`page` âm hoặc `size` ngoài 1–100.")
    @GetMapping
    @PreAuthorize("hasAnyAuthority('order:create', 'order:read')")
    OrderViews.Page list(CurrentPrincipal principal, @RequestParam(required = false) List<OrderStatus> status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "newest") String sort, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        if (seller(principal)) {
            return OrderViewMapper.of(shopOrders.list(principal, status, from, to, "oldest".equals(sort), page, size));
        }
        return orders.list(principal.id(), status, page, size);
    }

    @Operation(operationId = "getMyOrder", summary = "Chi tiết đơn", description = "Bản chụp lúc đặt (tên, giá, lựa chọn, địa chỉ) và tiến trình; người thực hiện phía quán chỉ hiện là `SHOP`.")
    @ApiError(status = 404, code = "ORDER_NOT_FOUND", when = "Đơn không tồn tại hoặc không phải của người gọi (không tiết lộ đơn của người khác).")
    @GetMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('order:create', 'order:read')")
    OrderViews.Detail get(CurrentPrincipal principal, @PathVariable UUID id) {
        if (seller(principal)) {
            return OrderViewMapper.of(shopOrders.get(principal, id));
        }
        return orders.get(principal.id(), id);
    }

    /** Free until the shop starts preparing; {@code reason} is optional. */
    @Operation(operationId = "cancelMyOrder", summary = "Huỷ đơn", description = "Miễn phí khi đơn còn `PENDING_PAYMENT` (bỏ thanh toán), `PLACED` hoặc `CONFIRMED`; quán đã bắt đầu chuẩn bị thì không huỷ được, trừ khi đơn đang giao mà đã trễ hoặc quán báo sự cố (`deliveryWatch.customerMayCancel`): khi đó huỷ miễn phí, tiền đã trả online được hoàn đủ. Lý do không bắt buộc. Quán cũng dùng đường này, kể cả lúc đang giao (bắt buộc lý do, tính lỗi cho quán).")
    @ApiError(status = 404, code = "ORDER_NOT_FOUND", when = "Đơn không tồn tại hoặc không phải của người gọi (không tiết lộ đơn của người khác).")
    @ApiError(status = 409, code = "INVALID_TRANSITION", when = "Trạng thái hiện tại không cho phép bước này; `status` là trạng thái hiện tại.")
    @ApiError(status = 409, code = "ORDER_ALREADY_CHANGED", when = "Người khác vừa đổi trạng thái đơn trước; tải lại đơn để xem trạng thái mới.")
    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasAnyAuthority('order:cancel', 'order:write')")
    OrderViews.Detail cancel(CurrentPrincipal principal, @PathVariable UUID id, @Valid @RequestBody(required = false) OrderRequests.Cancel request) {
        String reason = request == null ? null : request.reason();
        if (seller(principal)) {
            // after confirming a shop may still cancel; the reason is required and it counts against the shop
            return OrderViewMapper.of(shopOrders.move(principal, id, OrderStatus.CANCELLED, reason));
        }
        return orders.cancel(principal.id(), id, reason);
    }

    /** The bank-transfer details again while the order is still unpaid. */
    @Operation(operationId = "retryOrderPayment", summary = "Thanh toán lại", description = "Lấy lại thông tin chuyển khoản của đơn `ONLINE` còn chờ thanh toán (mở lần chuyển khoản mới nếu lần trước đã hết hạn). Trả về đơn kèm `payment`.")
    @ApiError(status = 404, code = "ORDER_NOT_FOUND", when = "Đơn không tồn tại hoặc không phải của người gọi (không tiết lộ đơn của người khác).")
    @ApiError(status = 409, code = "PAYMENT_NOT_PENDING", when = "Đơn không phải đơn `ONLINE` đang chờ thanh toán.")
    @ApiError(status = 409, code = "PAYMENT_EXPIRED", when = "Đã quá thời hạn thanh toán (15 phút); đơn sắp tự huỷ.")
    @ApiError(status = 409, code = "ALREADY_PAID", when = "Đơn đã được thanh toán.")
    @PreAuthorize("hasAuthority('order:create')")
    @PostMapping("/{id}/pay")
    OrderViews.Detail pay(CurrentPrincipal principal, @PathVariable UUID id) {
        return orders.pay(principal.id(), id);
    }

    /** The customer has it in hand; the shop can also mark it delivered and the first one wins. */
    @Operation(operationId = "confirmOrderReceived", summary = "Xác nhận đã nhận món", description = "Khi đơn đang giao. Quán cũng có thể đánh dấu đã giao; ai trước được tính.")
    @ApiError(status = 404, code = "ORDER_NOT_FOUND", when = "Đơn không tồn tại hoặc không phải của người gọi (không tiết lộ đơn của người khác).")
    @ApiError(status = 409, code = "INVALID_TRANSITION", when = "Trạng thái hiện tại không cho phép bước này; `status` là trạng thái hiện tại.")
    @ApiError(status = 409, code = "ORDER_ALREADY_CHANGED", when = "Người khác vừa đổi trạng thái đơn trước; tải lại đơn để xem trạng thái mới.")
    @PreAuthorize("hasAuthority('order:create')")
    @PostMapping("/{id}/received")
    OrderViews.Detail received(CurrentPrincipal principal, @PathVariable UUID id) {
        return orders.received(principal.id(), id);
    }

    @Operation(operationId = "confirmOrder", summary = "Quán nhận đơn", description = "Dành cho quán. Đơn mới phải được trả lời trong 10 phút, nếu không hệ thống tự từ chối.")
    @ApiError(status = 404, code = "ORDER_NOT_FOUND", when = "Đơn không tồn tại hoặc không phải của quán người gọi.")
    @ApiError(status = 409, code = "INVALID_TRANSITION", when = "Trạng thái hiện tại không cho phép bước này; `status` là trạng thái hiện tại.")
    @PostMapping("/{id}/confirm")
    @PreAuthorize("hasAuthority('order:write')")
    OrderViews.Detail confirm(CurrentPrincipal principal, @PathVariable UUID id) {
        return OrderViewMapper.of(shopOrders.move(principal, id, OrderStatus.CONFIRMED, null));
    }

    @Operation(operationId = "rejectOrder", summary = "Quán từ chối đơn", description = "Dành cho quán. Bắt buộc có lý do.")
    @ApiError(status = 404, code = "ORDER_NOT_FOUND", when = "Đơn không tồn tại hoặc không phải của quán người gọi.")
    @ApiError(status = 409, code = "INVALID_TRANSITION", when = "Trạng thái hiện tại không cho phép bước này; `status` là trạng thái hiện tại.")
    @PostMapping("/{id}/reject")
    @PreAuthorize("hasAuthority('order:write')")
    OrderViews.Detail reject(CurrentPrincipal principal, @PathVariable UUID id, @Valid @RequestBody MerchantOrderRequests.Reason request) {
        return OrderViewMapper.of(shopOrders.move(principal, id, OrderStatus.REJECTED, request.reason()));
    }

    @Operation(operationId = "getDeliveryRoute", summary = "Đường đi giao đơn", description = "Dành cho quán. Vị trí quán, vị trí giao hàng của khách và tuyến đường bộ giữa hai điểm để vẽ lên bản đồ. Chỉ khi đơn đã nhận và chưa giao xong (`CONFIRMED`, `PREPARING`, `OUT_FOR_DELIVERY`): vị trí của khách chỉ chia sẻ trong lúc quán còn phải giao. Khi dịch vụ tính đường không phản hồi, vẫn trả về hai điểm, không có quãng đường và tuyến.")
    @ApiError(status = 404, code = "ORDER_NOT_FOUND", when = "Đơn không tồn tại hoặc không phải của quán người gọi.")
    @ApiError(status = 409, code = "ROUTE_NOT_AVAILABLE", when = "Đơn chưa được nhận hoặc đã kết thúc; `status` là trạng thái hiện tại.")
    @ApiError(status = 409, code = "SHOP_NOT_APPROVED", when = "Người gọi chưa có cửa hàng được duyệt.")
    @ApiError(status = 429, code = "TOO_MANY_REQUESTS", when = "Gửi quá nhiều lần trong thời gian ngắn; đợi rồi thử lại.")
    @GetMapping("/{id}/route")
    @PreAuthorize("hasAuthority('order:read')")
    OrderViews.DeliveryRoute route(CurrentPrincipal principal, @PathVariable UUID id) {
        return OrderViewMapper.of(shopOrders.route(principal, id));
    }

    @Operation(operationId = "reportDeliveryIncident", summary = "Quán báo sự cố khi đang giao", description = "Dành cho quán, khi đơn `OUT_FOR_DELIVERY`: lý do (`VEHICLE`, `ACCIDENT`, `TRAFFIC`, `WEATHER`, `LOST`, `OTHER`), ghi chú và cần thêm bao nhiêu phút (5 đến 120). Khách nhận thông báo kèm giờ dự kiến mới và được huỷ miễn phí. Tối đa 3 lần mỗi đơn; không giao được nữa thì huỷ đơn kèm lý do.")
    @ApiError(status = 404, code = "ORDER_NOT_FOUND", when = "Đơn không tồn tại hoặc không phải của quán người gọi.")
    @ApiError(status = 409, code = "NOT_OUT_FOR_DELIVERY", when = "Đơn không ở bước đang giao; `status` là trạng thái hiện tại.")
    @ApiError(status = 409, code = "TOO_MANY_INCIDENT_REPORTS", when = "Đơn đã báo sự cố 3 lần.")
    @ApiError(status = 409, code = "SHOP_NOT_APPROVED", when = "Người gọi chưa có cửa hàng được duyệt.")
    @PostMapping("/{id}/delivery-incidents")
    @PreAuthorize("hasAuthority('order:write')")
    OrderViews.Detail reportDeliveryIncident(CurrentPrincipal principal, @PathVariable UUID id, @Valid @RequestBody OrderRequests.DeliveryIncident request) {
        return OrderViewMapper.of(shopOrders.reportDeliveryIncident(principal, id, request.reason(), request.note(), request.delayMinutes()));
    }

    @Operation(operationId = "reportCourierPosition", summary = "Người đi giao gửi vị trí", description = "Dành cho quán. App của người đi giao gửi vị trí điện thoại khoảng 10 giây một lần trong lúc đơn `OUT_FOR_DELIVERY`; khách của đơn nhận ngay qua socket (`type: courier`). Chỉ giữ vị trí mới nhất trong 2 phút, không lưu lại, và xoá khi đơn kết thúc.")
    @ApiError(status = 404, code = "ORDER_NOT_FOUND", when = "Đơn không tồn tại hoặc không phải của quán người gọi.")
    @ApiError(status = 409, code = "COURIER_NOT_AVAILABLE", when = "Đơn không ở bước đang giao; `status` là trạng thái hiện tại.")
    @ApiError(status = 409, code = "SHOP_NOT_APPROVED", when = "Người gọi chưa có cửa hàng được duyệt.")
    @ApiError(status = 429, code = "TOO_MANY_REQUESTS", when = "Gửi dày hơn 30 lần một phút cho một đơn.")
    @ApiResponse(responseCode = "204", description = "Đã nhận vị trí.")
    @PutMapping("/{id}/courier")
    @PreAuthorize("hasAuthority('order:write')")
    ResponseEntity<Void> reportCourier(CurrentPrincipal principal, @PathVariable UUID id, @Valid @RequestBody OrderRequests.CourierPosition request) {
        shopOrders.reportCourier(principal, id, request.lat(), request.lng(), Instant.now());
        return ResponseEntity.noContent().build();
    }

    @Operation(operationId = "getCourierTrack", summary = "Theo dõi đơn trên bản đồ", description = "Dành cho khách, từ lúc đặt tới khi giao xong (`PENDING_PAYMENT` tới `OUT_FOR_DELIVERY`). Quán, chỗ giao và đường đi giữa hai nơi; khi đơn đang giao thì thêm vị trí người đi giao (nếu đã có), phần đường còn lại và thời gian ước tính. Mở màn hình thì gọi một lần, sau đó nghe tin `courier` trên socket và gọi lại khi cần vẽ lại đường (vd. mỗi 30 giây).")
    @ApiError(status = 404, code = "ORDER_NOT_FOUND", when = "Đơn không tồn tại hoặc không phải của khách.")
    @ApiError(status = 409, code = "COURIER_NOT_AVAILABLE", when = "Đơn đã kết thúc (giao xong, huỷ, từ chối); `status` là trạng thái hiện tại.")
    @GetMapping("/{id}/courier")
    @PreAuthorize("hasAuthority('order:create')")
    OrderViews.CourierTrack courierTrack(CurrentPrincipal principal, @PathVariable UUID id) {
        return OrderViewMapper.of(courier.track(principal.id(), id, Instant.now()));
    }

    @Operation(operationId = "moveOrder", summary = "Quán chuyển đơn sang bước tiếp theo", description = "Dành cho quán. Từng bước một: `CONFIRMED` sang `PREPARING`, rồi `OUT_FOR_DELIVERY`, rồi `DELIVERED`.")
    @ApiError(status = 404, code = "ORDER_NOT_FOUND", when = "Đơn không tồn tại hoặc không phải của quán người gọi.")
    @ApiError(status = 409, code = "INVALID_TRANSITION", when = "Trạng thái hiện tại không cho phép bước này; `status` là trạng thái hiện tại.")
    @PostMapping("/{id}/status")
    @PreAuthorize("hasAuthority('order:write')")
    OrderViews.Detail move(CurrentPrincipal principal, @PathVariable UUID id, @Valid @RequestBody MerchantOrderRequests.Step request) {
        return OrderViewMapper.of(shopOrders.move(principal, id, request.to(), null));
    }
}
