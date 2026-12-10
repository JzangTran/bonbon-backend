package com.bonbon.backend.commerce.order.controller;

import java.util.List;
import java.util.UUID;

import com.bonbon.backend.marketplace.merchant.services.ShopCatalogService;
import com.bonbon.backend.marketplace.merchant.services.VoucherService;
import com.bonbon.backend.commerce.order.dto.VendorPage;
import com.bonbon.backend.commerce.order.models.ReviewViews;
import com.bonbon.backend.commerce.order.services.ReviewService;
import com.bonbon.backend.commerce.order.services.VendorBrowseService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.bonbon.backend.shared.openapi.ApiError;
import com.bonbon.backend.shared.openapi.ApiTags;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** Public: guests browse shops and menus before logging in. */
@Tag(name = ApiTags.CUSTOMER_BROWSE, description = "Tìm quán giao tới một điểm và xem thực đơn, không cần đăng nhập.")
@RestController
@RequestMapping("/api/vendors")
class VendorController {

    private final VendorBrowseService browse;
    private final ReviewService reviews;
    private final VoucherService vouchers;

    VendorController(VendorBrowseService browse, ReviewService reviews, VoucherService vouchers) {
        this.vouchers = vouchers;
        this.browse = browse;
        this.reviews = reviews;
    }

    /** {@code sort}: {@code distance} (default; open shops first) or {@code name}. */
    @Operation(operationId = "listShopsInArea", summary = "Quán giao tới điểm này", description = "Quán có bán kính giao riêng phủ tới toạ độ, quán đang mở trước rồi gần trước (`sort=name` để xếp theo tên). `q` tìm theo tên quán hoặc món, không phân biệt dấu. `categoryId` lọc theo ngành và mọi ngành con. Chỉ quán có ít nhất một món đặt được.")
    @ApiError(status = 400, code = "INVALID_POSITION", when = "Toạ độ ngoài phạm vi.")
    @ApiError(status = 400, code = "INVALID_PAGE", when = "`page` âm hoặc `size` ngoài 1–100.")
    @ApiError(status = 400, code = "INVALID_QUERY", when = "Từ khoá quá dài (tối đa 100 ký tự).")
    @ApiError(status = 400, code = "INVALID_SORT", when = "`sort` chỉ nhận `distance` hoặc `name`.")
    @GetMapping
    VendorPage inArea(@RequestParam double lat, @RequestParam double lng, @RequestParam(required = false) String q,
            @RequestParam(required = false) UUID categoryId, @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return browse.inArea(lat, lng, q, categoryId, sort, page, size);
    }

    /** Sold-out dishes are returned with {@code soldOut: true}; the stock number is never exposed. */
    @Operation(operationId = "getShopMenu", summary = "Thực đơn của quán", description = "Các mục có món, món hết có `soldOut: true`, kèm nhóm lựa chọn. Không bao giờ lộ số tồn kho. Gửi toạ độ để có khoảng cách.")
    @ApiError(status = 404, code = "VENDOR_NOT_FOUND", when = "Quán không tồn tại hoặc chưa được duyệt.")
    @ApiError(status = 400, code = "INVALID_POSITION", when = "Chỉ gửi một trong hai toạ độ, hoặc toạ độ ngoài phạm vi.")
    @GetMapping("/{id}/menu")
    ShopCatalogService.ShopMenu menu(@PathVariable UUID id, @RequestParam(required = false) Double lat,
            @RequestParam(required = false) Double lng) {
        return browse.menu(id, lat, lng);
    }

    @Operation(operationId = "getShopPlaceInfo", summary = "Thông tin chi tiết của quán", description = "Quán đang mở hay đóng và thời điểm đổi trạng thái tiếp theo theo giờ Việt Nam, kèm số đơn trung bình mỗi giờ trong 8 tuần gần nhất, tách ngày làm việc (T2 đến T6) và cuối tuần (T7, CN); số điện thoại, trang web, vị trí của quán và tối đa 5 món bán chạy. Không cần đăng nhập.")
    @ApiError(status = 404, code = "VENDOR_NOT_FOUND", when = "Quán không tồn tại hoặc chưa được duyệt.")
    @GetMapping("/{id}/place-info")
    com.bonbon.backend.commerce.order.dto.PlaceInfo placeInfo(@PathVariable UUID id) {
        return browse.placeInfo(id);
    }

    @Operation(operationId = "listShopVouchers", summary = "Ưu đãi của quán", description = "Voucher khách dùng được lúc này, sắp hết hạn trước. Không gồm voucher đã tắt, chưa đến ngày, đã hết hạn hoặc hết lượt. Không cần đăng nhập.")
    @GetMapping("/{id}/vouchers")
    List<VoucherService.Offer> vouchers(@PathVariable UUID id) {
        return vouchers.offers(id);
    }

    @Operation(operationId = "listShopReviews", summary = "Đánh giá của quán", description = "Công khai. `sort=NEWEST` (mặc định) mới nhất trước, `sort=TOP` nhiều sao nhất trước; `withPhotos=true` chỉ lấy đánh giá có ảnh. Chỉ gồm đánh giá đang hiển thị (đánh giá bị quản trị ẩn không có ở đây) kèm phản hồi của quán nếu có và số đánh giá của người viết ở mọi quán. Kèm điểm trung bình (một chữ số thập phân), số đánh giá và số đánh giá theo từng mức sao. Tên người đánh giá được rút gọn, không có thông tin đơn.")
    @ApiError(status = 404, code = "VENDOR_NOT_FOUND", when = "Quán không tồn tại hoặc chưa được duyệt.")
    @ApiError(status = 400, code = "INVALID_PAGE", when = "`page` âm hoặc `size` ngoài 1–100.")
    @ApiError(status = 400, code = "INVALID_SORT", when = "`sort` không phải `NEWEST` hoặc `TOP`.")
    @GetMapping("/{id}/reviews")
    ReviewViews.Page shopReviews(@PathVariable UUID id, @RequestParam(defaultValue = "NEWEST") String sort,
            @io.swagger.v3.oas.annotations.Parameter(description = "Chỉ đánh giá có ảnh.") @RequestParam(defaultValue = "false") boolean withPhotos, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        if (!"NEWEST".equals(sort) && !"TOP".equals(sort)) {
            throw new com.bonbon.backend.shared.exception.BusinessException(org.springframework.http.HttpStatus.BAD_REQUEST, "INVALID_SORT",
                    "Cách sắp xếp không hợp lệ.");
        }
        return reviews.forShop(id, "TOP".equals(sort), withPhotos, page, size);
    }
}
