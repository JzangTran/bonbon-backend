package com.bonbon.backend.commerce.order.controller;

import com.bonbon.backend.commerce.order.models.ReviewViews;
import com.bonbon.backend.commerce.order.services.ReviewService;
import com.bonbon.backend.shared.openapi.ApiError;
import com.bonbon.backend.shared.openapi.ApiTags;
import com.bonbon.backend.shared.security.CurrentPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** A photo uploaded before the review that carries it is posted or edited. */
@Tag(name = ApiTags.CUSTOMER_REVIEWS)
@RestController
@PreAuthorize("hasAuthority('review:create')")
class ReviewPhotoController {

    private final ReviewService reviews;

    ReviewPhotoController(ReviewService reviews) {
        this.reviews = reviews;
    }

    @Operation(operationId = "uploadReviewPhoto", summary = "Tải ảnh cho đánh giá", description = "Tải một ảnh (JPEG, PNG hoặc WEBP, tối đa 5 MB, kiểm tra theo nội dung tệp) trước khi đăng hoặc sửa đánh giá; ảnh hiện công khai cùng đánh giá. Gửi `key` trong `photoKeys`, tối đa 5 ảnh mỗi đánh giá. Giới hạn 30 ảnh mỗi giờ.")
    @ApiError(status = 413, code = "FILE_TOO_LARGE", when = "Ảnh vượt 5 MB.")
    @ApiError(status = 400, code = "IMAGE_INVALID", when = "Ảnh bị cắt dở hoặc không đúng cấu trúc tệp.")
    @ApiError(status = 400, code = "IMAGE_DIMENSIONS_TOO_LARGE", when = "Ảnh dài hơn 10.000 px một cạnh hoặc quá 50 triệu điểm ảnh.")
    @ApiError(status = 415, code = "UNSUPPORTED_FILE_TYPE", when = "Định dạng không được nhận (kiểm tra theo nội dung tệp).")
    @ApiError(status = 429, code = "TOO_MANY_UPLOADS", when = "Tải quá 30 ảnh trong một giờ.")
    @PostMapping(path = "/api/reviews/photos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ReviewViews.PhotoUpload upload(CurrentPrincipal principal, @RequestPart("file") MultipartFile file) {
        return reviews.uploadPhoto(principal.id(), file);
    }
}
