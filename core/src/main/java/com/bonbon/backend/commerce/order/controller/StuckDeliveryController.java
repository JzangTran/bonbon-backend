package com.bonbon.backend.commerce.order.controller;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import com.bonbon.backend.commerce.order.services.DeliveryProblemService;
import com.bonbon.backend.shared.openapi.ApiError;
import com.bonbon.backend.shared.openapi.ApiTags;
import com.bonbon.backend.shared.security.CurrentPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = ApiTags.ADMIN_STUCK_DELIVERIES, description = "Đơn đang giao đã quá giờ dự kiến một khoảng (mặc định 30 phút) mà quán không giao xong, không báo giờ mới, không huỷ. Quản trị viên liên hệ quán, hoặc huỷ giúp khách.")
@RestController
@RequestMapping("/api/stuck-deliveries")
class StuckDeliveryController {

    private final DeliveryProblemService problems;
    private final Clock clock;

    StuckDeliveryController(DeliveryProblemService problems, Clock clock) {
        this.problems = problems;
        this.clock = clock;
    }

    @Schema(name = "CancelStuckDeliveryRequest")
    record Cancel(@Schema(description = "Lý do huỷ, bắt buộc; khách và quán thấy trong lịch sử đơn.") @NotBlank @Size(max = 300) String reason) {
    }

    @Operation(operationId = "listStuckDeliveries", summary = "Danh sách đơn giao bị kẹt", description = "Chờ lâu nhất trước, tối đa 200 đơn. Mỗi đơn kèm quán, lúc giao đi, giờ dự kiến tới, trễ bao nhiêu phút, sự cố quán báo gần nhất (nếu có) và lần cuối nhận được vị trí người giao (nếu có). Đơn rời danh sách khi được giao, bị huỷ, hoặc quán báo sự cố kèm giờ mới.")
    @GetMapping
    @PreAuthorize("hasAuthority('admin-order:read')")
    List<DeliveryProblemService.Stuck> list() {
        return problems.stuck(clock.instant());
    }

    @Operation(operationId = "cancelStuckDelivery", summary = "Huỷ đơn bị kẹt giúp khách", description = "Chỉ khi đơn còn `OUT_FOR_DELIVERY`. Tiền đã trả online được hoàn đủ, tính lỗi giao hàng cho quán (`DELIVERY_FAILED`); khách và quán nhận thông báo. Lịch sử đơn ghi người huỷ và lý do.")
    @ApiError(status = 404, code = "ORDER_NOT_FOUND", when = "Không có đơn này.")
    @ApiError(status = 409, code = "NOT_OUT_FOR_DELIVERY", when = "Đơn không còn đang giao.")
    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasAuthority('admin-order:write')")
    ResponseEntity<Void> cancel(CurrentPrincipal principal, @PathVariable UUID id, @Valid @RequestBody Cancel request) {
        problems.cancelStuck(principal.id(), id, request.reason());
        return ResponseEntity.noContent().build();
    }
}
