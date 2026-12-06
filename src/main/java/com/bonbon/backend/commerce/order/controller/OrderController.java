package com.bonbon.backend.commerce.order.controller;

import java.util.List;
import java.util.UUID;

import com.bonbon.backend.shared.security.CurrentPrincipal;
import com.bonbon.backend.shared.web.ClientContext;
import com.bonbon.backend.commerce.order.models.OrderStatus;
import com.bonbon.backend.commerce.order.dto.MerchantOrderRequests;
import com.bonbon.backend.commerce.order.dto.OrderRequests;
import com.bonbon.backend.commerce.order.dto.OrderViews;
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

    OrderController(OrderService orders, MerchantOrderService shopOrders) {
        this.orders = orders;
        this.shopOrders = shopOrders;
    }

    /** The caller works a shop (the seller role); everyone else is a customer. Both see the same resource, scoped by who they are. */
    private static boolean seller(CurrentPrincipal principal) {
        return "SELLER".equals(principal.activeRole());
    }

    /**
     * Places a cash-on-delivery order. The same {@code Idempotency-Key} always returns the same order (200 on a
     * repeat, 201 the first time), so a retry after a timeout or a double tap never creates a second one.
     */
    @Operation(operationId = "placeOrder", summary = "Đặt đơn", description = "Thanh toán khi nhận hàng (`COD`) hoặc trực tuyến bằng MoMo (`ONLINE`, đơn từ 1.000 ₫ đến 50.000.000 ₫). Đơn `ONLINE` được tạo ở trạng thái `PENDING_PAYMENT` kèm `payment` (`deeplink`, `payUrl`, `qrCodeUrl`, `expiresAt`): mở `deeplink` để vào ứng dụng MoMo, hoặc `payUrl` khi chưa cài MoMo; quán chỉ thấy đơn sau khi đã thanh toán. Không gửi giá: máy chủ tính lại toàn bộ (giá món, lựa chọn, phí giao, ngưỡng miễn phí) và chụp lại vào đơn. Header `Idempotency-Key` (8–100 ký tự) bắt buộc: cùng khoá luôn trả về cùng một đơn (201 lần đầu, 200 khi lặp lại), nên thử lại hay bấm hai lần không tạo đơn thứ hai. Lỗi theo từng món có thêm `menuItemId`.")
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
    @Operation(operationId = "cancelMyOrder", summary = "Huỷ đơn", description = "Miễn phí khi đơn còn `PENDING_PAYMENT` (bỏ thanh toán), `PLACED` hoặc `CONFIRMED`; quán đã bắt đầu chuẩn bị thì không huỷ được. Lý do không bắt buộc.")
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

    /** A fresh MoMo attempt while the order is still unpaid. */
    @Operation(operationId = "retryOrderPayment", summary = "Thanh toán lại", description = "Tạo lần thanh toán MoMo mới cho đơn `ONLINE` còn chờ thanh toán (lần trước thất bại, hết hạn hoặc khách bỏ dở). Trả về đơn kèm `payment` mới. Chỉ trạng thái đơn từ máy chủ mới cho biết đã thanh toán, không tin việc quay lại từ MoMo.")
    @ApiError(status = 404, code = "ORDER_NOT_FOUND", when = "Đơn không tồn tại hoặc không phải của người gọi (không tiết lộ đơn của người khác).")
    @ApiError(status = 409, code = "PAYMENT_NOT_PENDING", when = "Đơn không phải đơn `ONLINE` đang chờ thanh toán.")
    @ApiError(status = 409, code = "PAYMENT_EXPIRED", when = "Đã quá thời hạn thanh toán (15 phút); đơn sắp tự huỷ.")
    @ApiError(status = 409, code = "ALREADY_PAID", when = "Đơn đã được thanh toán.")
    @PreAuthorize("hasAuthority('order:create')")
    @PostMapping("/{id}/pay")
    OrderViews.Detail pay(CurrentPrincipal principal, @PathVariable UUID id) {
        return orders.pay(principal.id(), id);
    }

    /** How to pay a bank transfer order. */
    @Operation(operationId = "getOrderBankTransfer", summary = "Thông tin chuyển khoản", description = "Tài khoản ngân hàng của quán, số tiền, nội dung chuyển khoản và mã VietQR để khách quét bằng ứng dụng ngân hàng. Tiền đi thẳng vào tài khoản quán; `received` thành true khi quán xác nhận đã nhận tiền.")
    @ApiError(status = 404, code = "ORDER_NOT_FOUND", when = "Đơn không tồn tại hoặc không phải của người gọi (không tiết lộ đơn của người khác).")
    @ApiError(status = 409, code = "NOT_A_BANK_TRANSFER", when = "Đơn không thanh toán bằng chuyển khoản.")
    @ApiError(status = 409, code = "BANK_TRANSFER_UNAVAILABLE", when = "Quán không còn tài khoản nhận chuyển khoản.")
    @PreAuthorize("hasAuthority('order:create')")
    @GetMapping("/{id}/bank-transfer")
    OrderViews.BankTransfer bankTransfer(CurrentPrincipal principal, @PathVariable UUID id) {
        return orders.bankTransfer(principal.id(), id);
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

    @Operation(operationId = "moveOrder", summary = "Quán chuyển đơn sang bước tiếp theo", description = "Dành cho quán. Từng bước một: `CONFIRMED` sang `PREPARING`, rồi `OUT_FOR_DELIVERY`, rồi `DELIVERED`.")
    @ApiError(status = 404, code = "ORDER_NOT_FOUND", when = "Đơn không tồn tại hoặc không phải của quán người gọi.")
    @ApiError(status = 409, code = "INVALID_TRANSITION", when = "Trạng thái hiện tại không cho phép bước này; `status` là trạng thái hiện tại.")
    @PostMapping("/{id}/status")
    @PreAuthorize("hasAuthority('order:write')")
    OrderViews.Detail move(CurrentPrincipal principal, @PathVariable UUID id, @Valid @RequestBody MerchantOrderRequests.Step request) {
        return OrderViewMapper.of(shopOrders.move(principal, id, request.to(), null));
    }

    @Operation(operationId = "markTransferReceived", summary = "Quán xác nhận đã nhận chuyển khoản", description = "Dành cho quán. Chỉ với đơn `BANK_TRANSFER` chưa thanh toán.")
    @ApiError(status = 404, code = "ORDER_NOT_FOUND", when = "Đơn không tồn tại hoặc không phải của quán người gọi.")
    @PostMapping("/{id}/transfer-received")
    @PreAuthorize("hasAuthority('order:write')")
    OrderViews.Detail transferReceived(CurrentPrincipal principal, @PathVariable UUID id) {
        return OrderViewMapper.of(shopOrders.markTransferReceived(principal, id));
    }
}
