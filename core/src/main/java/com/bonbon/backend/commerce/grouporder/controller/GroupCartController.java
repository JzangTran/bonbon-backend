package com.bonbon.backend.commerce.grouporder.controller;

import java.util.List;
import java.util.UUID;

import com.bonbon.backend.commerce.grouporder.dto.GroupCartRequests;
import com.bonbon.backend.commerce.grouporder.dto.GroupCartViews;
import com.bonbon.backend.commerce.grouporder.services.GroupCartService;
import com.bonbon.backend.commerce.order.dto.OrderViews;
import com.bonbon.backend.commerce.order.services.OrderService;
import com.bonbon.backend.shared.openapi.ApiError;
import com.bonbon.backend.shared.openapi.ApiTags;
import com.bonbon.backend.shared.security.CurrentPrincipal;
import com.bonbon.backend.shared.web.ClientContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = ApiTags.GROUP_ORDERS, description = "Đặt nhóm: nhiều người cùng chọn món từ một quán trong một giỏ chung. Người tạo giỏ (host) chốt giỏ, chọn địa chỉ, đặt thành MỘT đơn và trả tiền (tiền mặt hoặc chuyển khoản); thành viên chỉ sửa món của mình khi giỏ còn mở và xem đơn sau khi đặt. Giá và tình trạng món luôn tính lại khi đặt. Thay đổi trong giỏ được báo qua WebSocket `/ws/orders` (loại `group`), dữ liệu vẫn lấy lại qua các endpoint này.")
@RestController
@RequestMapping("/api/group-carts")
@Validated
@PreAuthorize("hasAuthority('order:create')")
class GroupCartController {

    private final GroupCartService carts;

    GroupCartController(GroupCartService carts) {
        this.carts = carts;
    }

    @Operation(operationId = "createGroupCart", summary = "Tạo giỏ nhóm", description = "Tạo giỏ cho một quán, người gọi là host. Trả về mã và đường dẫn để mời bạn bè. Giờ chốt không bắt buộc.")
    @ApiError(status = 404, code = "VENDOR_NOT_FOUND", when = "Quán không tồn tại hoặc chưa được duyệt.")
    @ApiError(status = 400, code = "DEADLINE_IN_PAST", when = "Giờ chốt không ở tương lai.")
    @ApiError(status = 409, code = "CANNOT_ORDER_OWN_SHOP", when = "Quán là của chính người gọi.")
    @ApiError(status = 409, code = "TOO_MANY_OPEN_CARTS", when = "Đã có 3 giỏ nhóm chưa xong.")
    @PostMapping
    ResponseEntity<GroupCartViews.Created> create(CurrentPrincipal principal, @Valid @RequestBody GroupCartRequests.Create request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(carts.create(principal.id(), request));
    }

    @Operation(operationId = "listMyGroupCarts", summary = "Giỏ nhóm của tôi", description = "Các giỏ tôi tạo hoặc tham gia, mới nhất trước (tối đa 30).")
    @GetMapping
    List<GroupCartViews.Summary> mine(CurrentPrincipal principal) {
        return carts.mine(principal.id());
    }

    @Operation(operationId = "joinGroupCart", summary = "Vào giỏ nhóm bằng mã", description = "Vào lại giỏ đã tham gia thì trả về giỏ như cũ. Mã sai và giỏ không tồn tại cùng trả 404 để không dò được mã.")
    @ApiError(status = 404, code = "CART_NOT_FOUND", when = "Mã không đúng.")
    @ApiError(status = 409, code = "CART_CLOSED", when = "Giỏ đã chốt hoặc đã đóng.")
    @ApiError(status = 409, code = "CANNOT_ORDER_OWN_SHOP", when = "Quán là của chính người gọi.")
    @ApiError(status = 409, code = "TOO_MANY_JOINED_CARTS", when = "Đang ở trong 5 giỏ nhóm.")
    @PostMapping("/join")
    GroupCartViews.Cart join(CurrentPrincipal principal, @Valid @RequestBody GroupCartRequests.Join request) {
        return carts.join(principal.id(), request.code());
    }

    @Operation(operationId = "getGroupCart", summary = "Xem giỏ nhóm", description = "Thành viên, món của từng người với giá hiện tại và tình trạng bán, tiền từng người, tổng so với đơn tối thiểu và mức miễn phí giao. Mã mời chỉ host thấy.")
    @ApiError(status = 404, code = "CART_NOT_FOUND", when = "Không có giỏ này hoặc người gọi không ở trong giỏ.")
    @GetMapping("/{id}")
    GroupCartViews.Cart get(CurrentPrincipal principal, @PathVariable UUID id) {
        return carts.get(principal.id(), id);
    }

    @Operation(operationId = "addGroupCartItem", summary = "Thêm món vào giỏ nhóm", description = "Chỉ khi giỏ còn mở, mỗi người tối đa 20 dòng. Kiểm tra món và lựa chọn như giỏ thường.")
    @ApiError(status = 404, code = "CART_NOT_FOUND", when = "Không có giỏ này hoặc người gọi không ở trong giỏ.")
    @ApiError(status = 409, code = "CART_NOT_OPEN", when = "Giỏ đã chốt hoặc đã đóng.")
    @ApiError(status = 409, code = "TOO_MANY_LINES", when = "Đã đủ 20 dòng món của người này.")
    @ApiError(status = 409, code = "ITEM_UNAVAILABLE", when = "Món không còn bán hoặc không thuộc quán của giỏ; có `menuItemId`.")
    @ApiError(status = 400, code = "OPTION_COUNT_INVALID", when = "Số lựa chọn trong một nhóm ngoài min/max.")
    @ApiError(status = 400, code = "OPTION_DUPLICATED", when = "Một lựa chọn bị chọn hai lần.")
    @ApiError(status = 400, code = "OPTION_NOT_OFFERED", when = "Lựa chọn không thuộc món.")
    @ApiError(status = 409, code = "OPTION_UNAVAILABLE", when = "Lựa chọn đã hết.")
    @PostMapping("/{id}/items")
    GroupCartViews.Cart addItem(CurrentPrincipal principal, @PathVariable UUID id, @Valid @RequestBody GroupCartRequests.Item request) {
        return carts.addItem(principal.id(), id, request);
    }

    @Operation(operationId = "updateGroupCartItem", summary = "Sửa món của mình", description = "Đổi số lượng, lựa chọn, ghi chú của dòng do chính mình thêm (`menuItemId` trong body bị bỏ qua). Không gửi `optionIds` thì giữ nguyên các lựa chọn cũ.")
    @ApiError(status = 404, code = "CART_NOT_FOUND", when = "Không có giỏ này hoặc người gọi không ở trong giỏ.")
    @ApiError(status = 404, code = "ITEM_NOT_FOUND", when = "Không phải dòng của người gọi.")
    @ApiError(status = 409, code = "CART_NOT_OPEN", when = "Giỏ đã chốt hoặc đã đóng.")
    @ApiError(status = 409, code = "ITEM_UNAVAILABLE", when = "Món không còn bán.")
    @ApiError(status = 400, code = "OPTION_COUNT_INVALID", when = "Số lựa chọn trong một nhóm ngoài min/max.")
    @PatchMapping("/{id}/items/{itemId}")
    GroupCartViews.Cart updateItem(CurrentPrincipal principal, @PathVariable UUID id, @PathVariable UUID itemId,
            @Valid @RequestBody GroupCartRequests.Item request) {
        return carts.updateItem(principal.id(), id, itemId, request);
    }

    @Operation(operationId = "removeGroupCartItem", summary = "Xoá món khỏi giỏ nhóm", description = "Thành viên xoá món của mình; host xoá được món của bất kỳ ai.")
    @ApiError(status = 404, code = "CART_NOT_FOUND", when = "Không có giỏ này hoặc người gọi không ở trong giỏ.")
    @ApiError(status = 404, code = "ITEM_NOT_FOUND", when = "Không có dòng này, hoặc không phải của người gọi (và người gọi không phải host).")
    @ApiError(status = 409, code = "CART_NOT_OPEN", when = "Giỏ đã chốt hoặc đã đóng.")
    @DeleteMapping("/{id}/items/{itemId}")
    GroupCartViews.Cart removeItem(CurrentPrincipal principal, @PathVariable UUID id, @PathVariable UUID itemId) {
        return carts.removeItem(principal.id(), id, itemId);
    }

    @Operation(operationId = "setGroupCartDeadline", summary = "Đặt hoặc bỏ giờ chốt", description = "Host đặt giờ chốt (`closesAt`) hoặc bỏ giờ chốt (`null`), chỉ khi giỏ còn mở. Đến giờ giỏ tự chốt, host vẫn mở lại được.")
    @ApiError(status = 403, code = "NOT_CART_HOST", when = "Người gọi không phải host.")
    @ApiError(status = 409, code = "CART_NOT_OPEN", when = "Giỏ không còn mở.")
    @ApiError(status = 400, code = "DEADLINE_IN_PAST", when = "Giờ chốt không ở tương lai.")
    @PutMapping("/{id}/deadline")
    GroupCartViews.Cart deadline(CurrentPrincipal principal, @PathVariable UUID id, @RequestBody GroupCartRequests.Deadline request) {
        return carts.setDeadline(principal.id(), id, request.closesAt());
    }

    @Operation(operationId = "lockGroupCart", summary = "Chốt giỏ nhóm", description = "Host chốt giỏ: không ai sửa món nữa. Các thành viên được báo.")
    @ApiError(status = 403, code = "NOT_CART_HOST", when = "Người gọi không phải host.")
    @ApiError(status = 409, code = "CART_NOT_OPEN", when = "Giỏ không còn mở.")
    @PostMapping("/{id}/lock")
    GroupCartViews.Cart lock(CurrentPrincipal principal, @PathVariable UUID id) {
        return carts.lock(principal.id(), id);
    }

    @Operation(operationId = "reopenGroupCart", summary = "Mở lại giỏ nhóm", description = "Host mở lại giỏ đã chốt (kể cả chốt tự động). Giờ chốt đã qua bị xoá; đặt giờ mới bằng `PUT .../deadline`.")
    @ApiError(status = 403, code = "NOT_CART_HOST", when = "Người gọi không phải host.")
    @ApiError(status = 409, code = "CART_NOT_LOCKED", when = "Giỏ không ở trạng thái đã chốt.")
    @PostMapping("/{id}/reopen")
    GroupCartViews.Cart reopen(CurrentPrincipal principal, @PathVariable UUID id) {
        return carts.reopen(principal.id(), id);
    }

    @Operation(operationId = "rotateGroupCartCode", summary = "Đổi mã mời", description = "Mã cũ hết tác dụng; dùng khi đường dẫn bị lộ. Chỉ khi giỏ còn mở.")
    @ApiError(status = 403, code = "NOT_CART_HOST", when = "Người gọi không phải host.")
    @ApiError(status = 409, code = "CART_NOT_OPEN", when = "Giỏ không còn mở.")
    @PostMapping("/{id}/code/rotate")
    GroupCartViews.Cart rotate(CurrentPrincipal principal, @PathVariable UUID id) {
        return carts.rotateCode(principal.id(), id);
    }

    @Operation(operationId = "leaveGroupCart", summary = "Rời giỏ nhóm", description = "Món của mình bị xoá khỏi giỏ. Host không rời được (hãy huỷ giỏ).")
    @ApiError(status = 404, code = "CART_NOT_FOUND", when = "Không có giỏ này hoặc người gọi không ở trong giỏ.")
    @ApiError(status = 409, code = "HOST_CANNOT_LEAVE", when = "Người gọi là host.")
    @ApiError(status = 409, code = "CART_NOT_OPEN", when = "Giỏ đã chốt hoặc đã đóng.")
    @PostMapping("/{id}/leave")
    ResponseEntity<Void> leave(CurrentPrincipal principal, @PathVariable UUID id) {
        carts.leave(principal.id(), id);
        return ResponseEntity.noContent().build();
    }

    @Operation(operationId = "removeGroupCartMember", summary = "Mời thành viên ra khỏi giỏ", description = "Host xoá một thành viên và món của họ; người đó được báo.")
    @ApiError(status = 403, code = "NOT_CART_HOST", when = "Người gọi không phải host.")
    @ApiError(status = 404, code = "MEMBER_NOT_FOUND", when = "Không có thành viên này (host không tự xoá mình được).")
    @ApiError(status = 409, code = "CART_CLOSED", when = "Giỏ đã đặt hoặc đã đóng.")
    @DeleteMapping("/{id}/members/{customerId}")
    GroupCartViews.Cart removeMember(CurrentPrincipal principal, @PathVariable UUID id, @PathVariable UUID customerId) {
        return carts.removeMember(principal.id(), id, customerId);
    }

    @Operation(operationId = "cancelGroupCart", summary = "Huỷ giỏ nhóm", description = "Host huỷ giỏ khi chưa đặt; thành viên được báo.")
    @ApiError(status = 403, code = "NOT_CART_HOST", when = "Người gọi không phải host.")
    @ApiError(status = 409, code = "CART_CLOSED", when = "Giỏ đã đặt hoặc đã đóng.")
    @PostMapping("/{id}/cancel")
    GroupCartViews.Cart cancel(CurrentPrincipal principal, @PathVariable UUID id) {
        return carts.cancel(principal.id(), id);
    }

    @Operation(operationId = "placeGroupOrder", summary = "Đặt đơn nhóm", description = "Host đặt cả giỏ thành MỘT đơn, kiểm tra như đặt đơn thường trên tổng các món (quán mở, món còn bán, vùng giao, mã giảm giá, đơn tối thiểu, tồn kho) và tính theo tài khoản host. Giỏ được chốt trong lúc đặt và mở lại nếu đặt không được. Cùng `Idempotency-Key` trả đúng đơn đã tạo.")
    @ApiError(status = 404, code = "CART_NOT_FOUND", when = "Không có giỏ này hoặc người gọi không phải host.")
    @ApiError(status = 409, code = "CART_CLOSED", when = "Giỏ đã bị huỷ hoặc hết hạn.")
    @ApiError(status = 409, code = "CART_EMPTY", when = "Giỏ chưa có món.")
    @ApiError(status = 409, code = "ITEM_UNAVAILABLE", when = "Có món không còn bán; có `menuItemId`.")
    @ApiError(status = 409, code = "INSUFFICIENT_STOCK", when = "Một món không còn đủ số phần.")
    @ApiError(status = 409, code = "SHOP_CLOSED", when = "Quán đang đóng cửa.")
    @ApiError(status = 409, code = "OUT_OF_DELIVERY_RADIUS", when = "Địa chỉ ngoài vùng giao của quán.")
    @ApiError(status = 409, code = "TOO_MANY_OPEN_ORDERS", when = "Host đang có quá nhiều đơn chưa xong.")
    @ApiError(status = 400, code = "BELOW_MIN_ORDER", when = "Tổng cả nhóm chưa đạt đơn tối thiểu; có `minOrderValue`.")
    @ApiError(status = 400, code = "ONLINE_AMOUNT_OUT_OF_RANGE", when = "Đơn `ONLINE` ngoài khoảng 1.000 ₫ đến 50.000.000 ₫.")
    @ApiResponse(responseCode = "201", description = "Đã tạo đơn.", content = @Content(schema = @Schema(implementation = OrderViews.Detail.class)))
    @ApiResponse(responseCode = "200", description = "Cùng `Idempotency-Key`: trả đơn đã tạo trước đó.", content = @Content(schema = @Schema(implementation = OrderViews.Detail.class)))
    @PostMapping("/{id}/order")
    ResponseEntity<OrderViews.Detail> place(CurrentPrincipal principal, @PathVariable UUID id,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(min = 8, max = 100) String idempotencyKey,
            @Valid @RequestBody GroupCartRequests.Place request, HttpServletRequest http) {
        OrderService.Placed placed = carts.place(principal, id, idempotencyKey, request, ClientContext.from(http), http.getHeader("User-Agent"));
        return ResponseEntity.status(placed.created() ? HttpStatus.CREATED : HttpStatus.OK).body(placed.order());
    }
}
