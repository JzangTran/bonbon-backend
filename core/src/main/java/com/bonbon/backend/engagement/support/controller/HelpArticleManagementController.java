package com.bonbon.backend.engagement.support.controller;

import java.util.UUID;

import com.bonbon.backend.shared.openapi.ApiError;
import com.bonbon.backend.shared.openapi.ApiTags;
import com.bonbon.backend.shared.security.CurrentPrincipal;
import com.bonbon.backend.engagement.support.dto.HelpRequests;
import com.bonbon.backend.engagement.support.dto.HelpViews;
import com.bonbon.backend.engagement.support.dto.HelpChatDtos;
import com.bonbon.backend.engagement.support.services.HelpArticleService;
import com.bonbon.backend.engagement.support.services.HelpChatService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = ApiTags.ADMIN_HELP, description = "Quản trị viên soạn bài cho trung tâm trợ giúp: tiêu đề, nội dung, đối tượng (mọi người, khách, người bán), từ khoá tìm kiếm và trạng thái nháp hoặc đã đăng. Bài nháp chỉ quản trị viên thấy. Xoá là xoá hẳn.")
@RestController
@RequestMapping("/api/help-center/articles")
@PreAuthorize("hasAuthority('help-center:write')")
@Validated
class HelpArticleManagementController {

    private final HelpArticleService help;
    private final HelpChatService chat;

    HelpArticleManagementController(HelpArticleService help, HelpChatService chat) {
        this.help = help;
        this.chat = chat;
    }

    @Operation(operationId = "listUnansweredHelpQuestions", summary = "Câu hỏi trợ lý tự động chưa trả lời được",
            description = "Câu hỏi không khớp bài trợ giúp nào trong `days` ngày qua, gộp các câu giống nhau (không phân biệt dấu), hỏi nhiều nhất trước. Dùng để viết thêm bài hoặc thêm từ khoá.")
    @ApiError(status = 400, code = "INVALID_RANGE", when = "`days` ngoài 1–90 hoặc `limit` ngoài 1–200.")
    @GetMapping("/unanswered-questions")
    java.util.List<HelpChatDtos.Unanswered> unanswered(@RequestParam(defaultValue = "30") int days, @RequestParam(defaultValue = "50") int limit) {
        return chat.unanswered(days, limit);
    }

    @Operation(operationId = "listAdminHelpArticles", summary = "Danh sách bài trợ giúp (kể cả nháp)", description = "Mới cập nhật trước. `status` lọc DRAFT hoặc PUBLISHED, `q` tìm như phía người dùng. `audience` lọc ALL, CUSTOMER hoặc SELLER; `updatedFrom` và `updatedTo` giữ các bài sửa lần cuối trong khoảng ngày đó, theo giờ Việt Nam.")
    @ApiError(status = 400, code = "INVALID_FILTER", when = "`audience` không phải ALL, CUSTOMER hoặc SELLER.")
    @ApiError(status = 400, code = "INVALID_RANGE", when = "Khoảng ngày bị ngược.")
    @ApiError(status = 400, code = "INVALID_STATUS", when = "`status` không phải DRAFT hoặc PUBLISHED.")
    @ApiError(status = 400, code = "INVALID_PAGE", when = "`page` âm hoặc `size` ngoài 1–100.")
    @GetMapping
    HelpViews.AdminArticles list(@RequestParam(required = false) String status, @RequestParam(required = false) String q, @RequestParam(required = false) String audience,
            @RequestParam(required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate updatedFrom,
            @RequestParam(required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate updatedTo,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return help.list(status, q, audience, updatedFrom, updatedTo, page, size);
    }

    @Operation(operationId = "getAdminHelpArticle", summary = "Chi tiết một bài", description = "Bài ở bất kỳ trạng thái nào.")
    @ApiError(status = 404, code = "ARTICLE_NOT_FOUND", when = "Không có bài này.")
    @GetMapping("/{id}")
    HelpViews.AdminArticle get(@PathVariable UUID id) {
        return help.adminGet(id);
    }

    @Operation(operationId = "createHelpArticle", summary = "Tạo bài trợ giúp", description = "Mặc định là nháp; đặt `status` là PUBLISHED để đăng ngay. Từ khoá được chuẩn hoá về chữ thường và bỏ trùng.")
    @ApiResponse(responseCode = "201", description = "Đã tạo.")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    HelpViews.AdminArticle create(CurrentPrincipal principal, @Valid @RequestBody HelpRequests.Create request) {
        return help.create(principal.id(), request);
    }

    @Operation(operationId = "updateHelpArticle", summary = "Sửa bài trợ giúp", description = "Chỉ các trường được gửi mới đổi. Đổi `status` về DRAFT để gỡ bài khỏi người dùng mà không xoá.")
    @ApiError(status = 404, code = "ARTICLE_NOT_FOUND", when = "Không có bài này.")
    @PatchMapping("/{id}")
    HelpViews.AdminArticle update(@PathVariable UUID id, @Valid @RequestBody HelpRequests.Update request) {
        return help.update(id, request);
    }

    @Operation(operationId = "deleteHelpArticle", summary = "Xoá bài trợ giúp", description = "Xoá hẳn, không hoàn tác được. Muốn tạm ẩn thì chuyển về nháp.")
    @ApiError(status = 404, code = "ARTICLE_NOT_FOUND", when = "Không có bài này.")
    @ApiResponse(responseCode = "204", description = "Đã xoá.")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable UUID id) {
        help.delete(id);
    }
}
