package com.bonbon.backend.activity.controller;

import java.util.UUID;

import com.bonbon.backend.activity.dto.ActivityRequests;
import com.bonbon.backend.activity.dto.ActivityViews;
import com.bonbon.backend.activity.services.ActivityService;
import com.bonbon.backend.shared.openapi.ApiError;
import com.bonbon.backend.shared.openapi.ApiTags;
import com.bonbon.backend.shared.security.CurrentPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = ApiTags.CUSTOMER_ACTIVITY, description = "App ghi lại khách tìm gì, thấy gì, mở quán và món nào, thêm bớt gì trong giỏ, để nền tảng hiểu thói quen (khung giờ, mức giá, loại món) và sắp xếp danh sách hợp ý hơn. Dữ liệu chỉ dùng trong nền tảng, giữ 180 ngày, có trong file tải dữ liệu cá nhân, và khách xoá được bất cứ lúc nào.")
@RestController
@RequestMapping("/api/activity")
class ActivityController {

    private final ActivityService activity;

    ActivityController(ActivityService activity) {
        this.activity = activity;
    }

    @Operation(operationId = "recordActivity", summary = "Gửi sự kiện hoạt động", description = """
            Không bắt buộc đăng nhập: khách chưa đăng nhập được ghi theo `deviceId`. Có token khách hàng thì sự kiện gắn với tài khoản. \
            Trường cần theo `type`: `SEARCH` cần `query`; `CATEGORY_OPEN` cần `categoryId`; `IMPRESSION` cần `surface` và `items`; \
            `SHOP_VIEW`, `CHECKOUT_START` cần `shopId`; `DISH_VIEW` cần `dishId`, `shopId`; `CART_ADD`, `CART_REMOVE` cần `dishId`, `shopId`, `quantity`; \
            `APP_OPEN` không cần gì. Sự kiện thiếu trường bị bỏ chứ không làm hỏng cả lô. Nền tảng `X-App-Platform` (ANDROID, IOS) và `X-App-Version` lấy từ header. \
            Giới hạn 30 lô mỗi phút cho mỗi thiết bị.""")
    @ApiError(status = 400, code = "VALIDATION_FAILED", when = "Thiếu `deviceId`, `sessionId`, không có sự kiện, hơn 50 sự kiện, hoặc một trường sai kiểu, quá dài.")
    @ApiError(status = 429, code = "TOO_MANY_REQUESTS", when = "Hơn 30 lô trong một phút từ cùng thiết bị.")
    @PostMapping("/events")
    @PreAuthorize("permitAll()") // guests too: they are told apart by the install id
    ActivityViews.Receipt record(@AuthenticationPrincipal Jwt jwt, @RequestHeader(value = "X-App-Platform", required = false) String platform,
            @RequestHeader(value = "X-App-Version", required = false) String version, @Valid @RequestBody ActivityRequests.Batch batch) {
        UUID customer = null;
        if (jwt != null) {
            CurrentPrincipal principal = CurrentPrincipal.from(jwt);
            customer = principal.can("order:create") ? principal.id() : null;
        }
        return activity.record(new ActivityService.Sender(customer, platform(platform), version == null || version.isBlank() ? null : version.strip()), batch);
    }

    @Operation(operationId = "clearMyActivity", summary = "Xoá lịch sử hoạt động", description = "Xoá mọi sự kiện đã ghi khi khách đăng nhập. Danh sách gợi ý sẽ không còn dựa trên thói quen cũ.")
    @DeleteMapping("/events")
    @PreAuthorize("hasAuthority('order:create')")
    ActivityViews.Cleared clear(CurrentPrincipal principal) {
        return activity.clear(principal.id());
    }

    private static String platform(String header) {
        if (header == null || header.isBlank()) {
            return "WEB";
        }
        String p = header.strip().toUpperCase();
        return p.equals("ANDROID") || p.equals("IOS") ? p : null;
    }
}
