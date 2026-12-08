package com.bonbon.backend.marketplace.merchant.controller;

import com.bonbon.backend.shared.security.CurrentPrincipal;
import com.bonbon.backend.marketplace.merchant.dto.ShopApplicationView;
import com.bonbon.backend.marketplace.merchant.dto.ShopProfileRequests;
import com.bonbon.backend.marketplace.merchant.services.AutoReplyService;
import com.bonbon.backend.marketplace.merchant.services.ShopProfileService;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.bonbon.backend.shared.openapi.ApiError;
import com.bonbon.backend.shared.openapi.ApiTags;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** An approved shop editing itself; reading stays on GET /api/merchant/shop. */
@Tag(name = ApiTags.SELLER_SHOP, description = "Quán đã được duyệt tự sửa thông tin, giờ mở cửa và tạm ngưng nhận đơn. Xem bằng `GET /api/merchant/shop`.")
@RestController
@RequestMapping("/api/merchant/shop")
@PreAuthorize("hasAuthority('vendor:write')")
class ShopProfileController {

    private final ShopProfileService profiles;
    private final AutoReplyService autoReplies;
    private final com.bonbon.backend.marketplace.merchant.services.PayoutAccountService payoutAccounts;

    ShopProfileController(ShopProfileService profiles, AutoReplyService autoReplies,
            com.bonbon.backend.marketplace.merchant.services.PayoutAccountService payoutAccounts) {
        this.profiles = profiles;
        this.autoReplies = autoReplies;
        this.payoutAccounts = payoutAccounts;
    }

    /** Partial update; a changed address returns the shop to PENDING until approved again. */
    @Operation(operationId = "updateMyShop", summary = "Sửa thông tin quán", description = "Chỉ trường gửi lên mới đổi. Đổi địa chỉ đưa quán về chờ duyệt lại; các trường khác áp dụng ngay.")
    @ApiError(status = 409, code = "SHOP_NOT_APPROVED", when = "Người gọi chưa có cửa hàng được duyệt; `status` cho biết trạng thái hồ sơ.")
    @ApiError(status = 400, code = "DELIVERY_RADIUS_TOO_LARGE", when = "Vượt bán kính giao tối đa.")
    @ApiError(status = 400, code = "ADDRESS_NOT_FOUND", when = "`placeId` không tra được.")
    @ApiError(status = 503, code = "GEOCODING_UNAVAILABLE", when = "Dịch vụ tra địa chỉ (Goong) tạm thời không phản hồi; thử lại sau.")
    @PatchMapping
    ShopApplicationView update(CurrentPrincipal principal, @Valid @RequestBody ShopProfileRequests.Update request) {
        return profiles.update(principal, request);
    }

    /** Full replacement of the weekly schedule. */
    @Operation(operationId = "replaceOpeningHours", summary = "Đặt giờ mở cửa", description = "Thay toàn bộ lịch tuần; danh sách rỗng là đóng cả tuần. Khung qua nửa đêm thuộc ngày bắt đầu.")
    @ApiError(status = 409, code = "SHOP_NOT_APPROVED", when = "Người gọi chưa có cửa hàng được duyệt; `status` cho biết trạng thái hồ sơ.")
    @ApiError(status = 400, code = "OPENING_HOURS_INVALID", when = "Khung giờ không hợp lệ.")
    @ApiError(status = 400, code = "OPENING_HOURS_OVERLAP", when = "Các khung giờ chồng nhau.")
    @ApiError(status = 400, code = "OPENING_HOURS_TOO_MANY", when = "Quá nhiều khung giờ trong một ngày.")
    @PutMapping("/opening-hours")
    ShopApplicationView openingHours(CurrentPrincipal principal, @Valid @RequestBody ShopProfileRequests.OpeningHours request) {
        return profiles.replaceOpeningHours(principal, request);
    }

    @Operation(operationId = "changeMyPayoutAccount", summary = "Đổi tài khoản nhận tiền",
            description = "Áp dụng ngay cho mã VietQR khách chuyển khoản và cho các lần nền tảng chi trả. Cần đăng nhập trong 10 phút gần nhất; chỉ tài khoản cửa hàng (không phải tài khoản chính hay thành viên). Tài khoản cũ được giữ làm lịch sử; chủ quán nhận thông báo. Nếu quán dùng SePay, nhớ liên kết tài khoản mới trong SePay.")
    @ApiError(status = 403, code = "REAUTH_REQUIRED", when = "Đăng nhập đã quá 10 phút.")
    @ApiError(status = 409, code = "SAME_PAYOUT_ACCOUNT", when = "Trùng tài khoản đang dùng.")
    @ApiError(status = 409, code = "SHOP_NOT_APPROVED", when = "Người gọi chưa có cửa hàng được duyệt.")
    @PutMapping("/payout-account")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('vendor:create')")
    ShopApplicationView payoutAccount(CurrentPrincipal principal, @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ShopProfileRequests.PayoutAccount request) {
        Object claim = jwt.getClaims().get(CurrentPrincipal.CLAIM_AUTH_TIME);
        return payoutAccounts.change(principal, claim instanceof Number n ? java.time.Instant.ofEpochSecond(n.longValue()) : null, request, java.time.Instant.now());
    }

    @Operation(operationId = "closeMyShop", summary = "Đóng cửa hàng", description = "Đóng hẳn cửa hàng, không mở lại được. Cần đăng nhập trong 10 phút gần nhất. Quán chuyển sang `CLOSING`: biến mất khỏi danh sách, không nhận đơn mới, nhưng các đơn đang làm vẫn làm tiếp và xem được thu nhập. Quán thành `CLOSED` khi không còn đơn đang làm, khiếu nại hoặc kháng nghị chưa xong, không còn tiền bị giữ và sổ cái đã về 0 (số dương được chi trả, số âm được thu hoặc xoá bởi quản trị viên). Muốn bán lại phải mở cửa hàng mới.")
    @ApiError(status = 403, code = "REAUTH_REQUIRED", when = "Đăng nhập đã quá 10 phút.")
    @ApiError(status = 400, code = "REASON_TEXT_REQUIRED", when = "Lý do OTHER thiếu ghi chú.")
    @ApiError(status = 409, code = "SHOP_CANNOT_CLOSE", when = "Cửa hàng không ở trạng thái đang hoạt động hoặc bị đình chỉ; `status` cho biết trạng thái.")
    @ApiError(status = 409, code = "SHOP_NOT_APPROVED", when = "Người gọi chưa có cửa hàng.")
    @PostMapping("/close")
    ShopApplicationView close(CurrentPrincipal principal, @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ShopProfileRequests.Close request) {
        Object claim = jwt.getClaims().get(CurrentPrincipal.CLAIM_AUTH_TIME);
        return profiles.requestClose(principal, claim instanceof Number n ? java.time.Instant.ofEpochSecond(n.longValue()) : null, request, java.time.Instant.now());
    }

    @Operation(operationId = "setMyShopLogo", summary = "Đặt logo quán", description = "Ảnh vuông hiện cạnh tên quán trong ứng dụng khách (JPG, PNG, WebP, tối đa 2 MB). Logo cũ được xoá sau khi lưu.")
    @ApiError(status = 409, code = "SHOP_NOT_APPROVED", when = "Người gọi chưa có cửa hàng được duyệt; `status` cho biết trạng thái hồ sơ.")
    @ApiError(status = 400, code = "FILE_REQUIRED", when = "Không có tệp trong trường `file`.")
    @ApiError(status = 413, code = "FILE_TOO_LARGE", when = "Tệp vượt 2 MB.")
    @ApiError(status = 400, code = "IMAGE_INVALID", when = "Ảnh bị cắt dở hoặc không đúng cấu trúc tệp.")
    @ApiError(status = 415, code = "UNSUPPORTED_FILE_TYPE", when = "Định dạng không được nhận (kiểm tra theo nội dung tệp, không theo tên).")
    @PutMapping(path = "/logo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ShopApplicationView setLogo(CurrentPrincipal principal, @RequestPart("file") MultipartFile file) {
        return profiles.setLogo(principal, file);
    }

    @Operation(operationId = "removeMyShopLogo", summary = "Gỡ logo quán", description = "Quán trở lại ô ảnh trống; tệp cũ được xoá sau khi lưu.")
    @ApiError(status = 409, code = "SHOP_NOT_APPROVED", when = "Người gọi chưa có cửa hàng được duyệt; `status` cho biết trạng thái hồ sơ.")
    @DeleteMapping("/logo")
    ShopApplicationView removeLogo(CurrentPrincipal principal) {
        return profiles.removeLogo(principal);
    }

    @Operation(operationId = "setMyShopCover", summary = "Đặt ảnh nền quán", description = "Ảnh ngang phía trên trang quán trong ứng dụng khách (JPG, PNG, WebP, tối đa 5 MB). Ảnh cũ được xoá sau khi lưu.")
    @ApiError(status = 409, code = "SHOP_NOT_APPROVED", when = "Người gọi chưa có cửa hàng được duyệt; `status` cho biết trạng thái hồ sơ.")
    @ApiError(status = 400, code = "FILE_REQUIRED", when = "Không có tệp trong trường `file`.")
    @ApiError(status = 413, code = "FILE_TOO_LARGE", when = "Tệp vượt 5 MB.")
    @ApiError(status = 400, code = "IMAGE_INVALID", when = "Ảnh bị cắt dở hoặc không đúng cấu trúc tệp.")
    @ApiError(status = 415, code = "UNSUPPORTED_FILE_TYPE", when = "Định dạng không được nhận (kiểm tra theo nội dung tệp, không theo tên).")
    @PutMapping(path = "/cover", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ShopApplicationView setCover(CurrentPrincipal principal, @RequestPart("file") MultipartFile file) {
        return profiles.setCover(principal, file);
    }

    @Operation(operationId = "removeMyShopCover", summary = "Gỡ ảnh nền quán", description = "Trang quán trở lại nền mặc định; tệp cũ được xoá sau khi lưu.")
    @ApiError(status = 409, code = "SHOP_NOT_APPROVED", when = "Người gọi chưa có cửa hàng được duyệt; `status` cho biết trạng thái hồ sơ.")
    @DeleteMapping("/cover")
    ShopApplicationView removeCover(CurrentPrincipal principal) {
        return profiles.removeCover(principal);
    }

    @Operation(operationId = "setAcceptingOrders", summary = "Tạm ngưng / nhận đơn lại", description = "Ghi đè lịch ngay lập tức; đơn đã nhận không bị ảnh hưởng. Tạm ngưng có thể kèm số phút (tự nhận đơn lại khi hết) và lý do. Ai bấm và lúc nào được ghi lại.")
    @ApiError(status = 409, code = "SHOP_NOT_APPROVED", when = "Người gọi chưa có cửa hàng được duyệt; `status` cho biết trạng thái hồ sơ.")
    @PutMapping("/accepting-orders")
    ShopApplicationView acceptingOrders(CurrentPrincipal principal, @Valid @RequestBody ShopProfileRequests.AcceptingOrders request) {
        return profiles.setAcceptingOrders(principal, request);
    }

    @Operation(operationId = "getMyAutoReply", summary = "Xem tin trả lời tự động", description = "Mặc định bật với câu chào sẵn.")
    @ApiError(status = 409, code = "SHOP_NOT_APPROVED", when = "Người gọi chưa có cửa hàng được duyệt.")
    @GetMapping("/auto-reply")
    ShopProfileRequests.AutoReply autoReply(CurrentPrincipal principal) {
        return autoReplies.get(principal);
    }

    @Operation(operationId = "setMyAutoReply", summary = "Đặt tin trả lời tự động",
            description = "Quán gửi tin này một lần khi khách nhắn mà quán chưa trả lời; tin quán gửi tiếp theo đặt lại lượt. Khách thấy tin như tin của quán, có nhãn tự động.")
    @ApiError(status = 409, code = "SHOP_NOT_APPROVED", when = "Người gọi chưa có cửa hàng được duyệt.")
    @ApiError(status = 400, code = "AUTO_REPLY_EMPTY", when = "Nội dung rỗng.")
    @PutMapping("/auto-reply")
    ShopProfileRequests.AutoReply setAutoReply(CurrentPrincipal principal, @Valid @RequestBody ShopProfileRequests.AutoReply request) {
        return autoReplies.update(principal, request);
    }
}
