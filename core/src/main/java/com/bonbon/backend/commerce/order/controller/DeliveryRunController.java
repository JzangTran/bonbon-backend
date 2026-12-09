package com.bonbon.backend.commerce.order.controller;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.bonbon.backend.commerce.order.dto.DeliveryRunRequests;
import com.bonbon.backend.commerce.order.services.DeliveryRunService;
import com.bonbon.backend.shared.openapi.ApiError;
import com.bonbon.backend.shared.openapi.ApiTags;
import com.bonbon.backend.shared.security.CurrentPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = ApiTags.SELLER_DELIVERY_RUNS, description = "Gom nhiều đơn của quán thành một chuyến giao. Hệ thống chỉ gợi ý và cảnh báo giờ; quán quyết định.")
@RestController
@RequestMapping("/api/merchant/delivery-runs")
class DeliveryRunController {

    private final DeliveryRunService runs;

    DeliveryRunController(DeliveryRunService runs) {
        this.runs = runs;
    }

    @Operation(operationId = "suggestDeliveryRuns", summary = "Gợi ý đơn đi chung", description = "Đơn đang làm của quán có điểm giao cách nhau không quá 150 m và đủ nhanh để mọi điểm tới trong 20 phút.")
    @ApiError(status = 409, code = "SHOP_NOT_APPROVED", when = "Người gọi chưa có cửa hàng được duyệt.")
    @GetMapping("/suggestions")
    @PreAuthorize("hasAuthority('order:read')")
    List<DeliveryRunService.Suggestion> suggestions(CurrentPrincipal principal) {
        return runs.suggestions(principal);
    }

    @Operation(operationId = "listActiveDeliveryRuns", summary = "Các chuyến đang chuẩn bị hoặc đang giao")
    @ApiError(status = 409, code = "SHOP_NOT_APPROVED", when = "Người gọi chưa có cửa hàng được duyệt.")
    @GetMapping
    @PreAuthorize("hasAuthority('order:read')")
    List<DeliveryRunService.Run> active(CurrentPrincipal principal) {
        return runs.active(principal);
    }

    @Operation(operationId = "createDeliveryRun", summary = "Tạo chuyến giao", description = "Từ 2 đơn đã nhận hoặc đang làm. Không gửi `ordered` thì thứ tự dừng được xếp theo đường gần nhất. Điểm sát giờ hoặc sẽ trễ cần `acknowledgeRisk=true`; từ đơn thứ 5 có `advice` nhắc mềm.")
    @ApiError(status = 409, code = "SHOP_NOT_APPROVED", when = "Người gọi chưa có cửa hàng được duyệt.")
    @ApiError(status = 404, code = "ORDER_NOT_FOUND", when = "Một đơn không tồn tại hoặc không phải của quán.")
    @ApiError(status = 409, code = "ORDER_IN_RUN", when = "Một đơn đã nằm trong chuyến khác.")
    @ApiError(status = 409, code = "ORDER_NOT_RUNNABLE", when = "Một đơn chưa được nhận hoặc đã giao xong.")
    @ApiError(status = 409, code = "RUN_RISK_UNCONFIRMED", when = "Có điểm sát giờ hoặc sẽ trễ mà chưa `acknowledgeRisk`.")
    @ApiError(status = 400, code = "RUN_TOO_SMALL", when = "Dưới 2 đơn.")
    @ApiError(status = 409, code = "SHOP_LOCATION_MISSING", when = "Quán chưa có vị trí trên bản đồ.")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('order:write')")
    DeliveryRunService.Run create(CurrentPrincipal principal, @Valid @RequestBody DeliveryRunRequests.Stops req) {
        return runs.create(principal, req.orderIds(), Boolean.TRUE.equals(req.ordered()), Boolean.TRUE.equals(req.acknowledgeRisk()));
    }

    @Operation(operationId = "getDeliveryRun", summary = "Chi tiết chuyến giao", description = "Điểm dừng theo thứ tự; khi chuyến chưa bắt đầu có thêm giờ dự kiến và mức rủi ro từng điểm.")
    @ApiError(status = 404, code = "RUN_NOT_FOUND", when = "Chuyến không tồn tại hoặc không phải của quán.")
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('order:read')")
    DeliveryRunService.Run get(CurrentPrincipal principal, @PathVariable UUID id) {
        return runs.get(principal, id);
    }

    @Operation(operationId = "setDeliveryRunStops", summary = "Đổi đơn hoặc thứ tự dừng", description = "Thay toàn bộ danh sách đơn và thứ tự của chuyến chưa bắt đầu. `warnings` nói đơn nào bị muộn thêm bao nhiêu phút.")
    @ApiError(status = 404, code = "RUN_NOT_FOUND", when = "Chuyến không tồn tại hoặc không phải của quán.")
    @ApiError(status = 409, code = "RUN_NOT_PLANNED", when = "Chuyến đã bắt đầu hoặc kết thúc.")
    @ApiError(status = 409, code = "RUN_RISK_UNCONFIRMED", when = "Có điểm sát giờ hoặc sẽ trễ mà chưa `acknowledgeRisk`.")
    @ApiError(status = 409, code = "ORDER_IN_RUN", when = "Một đơn đã nằm trong chuyến khác.")
    @PutMapping("/{id}/stops")
    @PreAuthorize("hasAuthority('order:write')")
    DeliveryRunService.Run setStops(CurrentPrincipal principal, @PathVariable UUID id, @Valid @RequestBody DeliveryRunRequests.Stops req) {
        return runs.setStops(principal, id, req.orderIds(), true, Boolean.TRUE.equals(req.acknowledgeRisk()));
    }

    @Operation(operationId = "startDeliveryRun", summary = "Bắt đầu giao chuyến", description = "Mọi đơn sang đang giao cùng lúc; mỗi điểm được hứa giờ đã tính cho điểm đó.")
    @ApiError(status = 404, code = "RUN_NOT_FOUND", when = "Chuyến không tồn tại hoặc không phải của quán.")
    @ApiError(status = 409, code = "RUN_NOT_PLANNED", when = "Chuyến đã bắt đầu hoặc kết thúc.")
    @ApiError(status = 409, code = "ORDER_NOT_READY", when = "Có đơn chưa ở trạng thái đang làm.")
    @PostMapping("/{id}/start")
    @PreAuthorize("hasAuthority('order:write')")
    DeliveryRunService.Run start(CurrentPrincipal principal, @PathVariable UUID id) {
        return runs.start(principal, id);
    }

    @Operation(operationId = "cancelDeliveryRun", summary = "Bỏ chuyến chưa bắt đầu", description = "Các đơn trở lại như cũ.")
    @ApiError(status = 404, code = "RUN_NOT_FOUND", when = "Chuyến không tồn tại hoặc không phải của quán.")
    @ApiError(status = 409, code = "RUN_NOT_PLANNED", when = "Chuyến đã bắt đầu hoặc kết thúc.")
    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasAuthority('order:write')")
    DeliveryRunService.Run cancel(CurrentPrincipal principal, @PathVariable UUID id) {
        return runs.cancel(principal, id);
    }

    @Operation(operationId = "reportDeliveryRunCourier", summary = "Gửi vị trí người giao cho cả chuyến", description = "Một vị trí, ghi cho mọi đơn còn đang giao của chuyến.")
    @ApiError(status = 404, code = "RUN_NOT_FOUND", when = "Chuyến không tồn tại hoặc không phải của quán.")
    @ApiError(status = 429, code = "TOO_MANY_REQUESTS", when = "Gửi vị trí quá dày.")
    @PutMapping("/{id}/courier")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('order:write')")
    void courier(CurrentPrincipal principal, @PathVariable UUID id, @Valid @RequestBody DeliveryRunRequests.Courier req) {
        runs.reportCourier(principal, id, req.lat(), req.lng(), Instant.now());
    }

    @Operation(operationId = "markDeliveryRunStopDelivered", summary = "Đã giao xong một điểm", description = "Cùng đường chuyển trạng thái giao xong của đơn; hết đơn đang giao thì chuyến xong.")
    @ApiError(status = 404, code = "RUN_NOT_FOUND", when = "Chuyến không tồn tại hoặc không phải của quán.")
    @ApiError(status = 404, code = "ORDER_NOT_IN_RUN", when = "Đơn không thuộc chuyến.")
    @ApiError(status = 409, code = "INVALID_TRANSITION", when = "Đơn không còn đang giao.")
    @PostMapping("/{id}/stops/{orderId}/delivered")
    @PreAuthorize("hasAuthority('order:write')")
    DeliveryRunService.Run delivered(CurrentPrincipal principal, @PathVariable UUID id, @PathVariable UUID orderId) {
        return runs.delivered(principal, id, orderId);
    }
}
