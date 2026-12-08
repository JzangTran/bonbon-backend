package com.bonbon.backend.engagement.assistant.controller;

import java.time.Instant;

import com.bonbon.backend.engagement.assistant.dto.AssistantRequests;
import com.bonbon.backend.engagement.assistant.dto.AssistantViews;
import com.bonbon.backend.engagement.assistant.services.AssistantService;
import com.bonbon.backend.shared.openapi.ApiError;
import com.bonbon.backend.shared.openapi.ApiTags;
import com.bonbon.backend.shared.security.CurrentPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** "Hỏi AI" for customers. */
@Tag(name = ApiTags.CUSTOMER_BROWSE)
@RestController
@RequestMapping("/api/assistant")
@PreAuthorize("hasAuthority('order:create')")
class AssistantController {

    private final AssistantService assistant;

    AssistantController(AssistantService assistant) {
        this.assistant = assistant;
    }

    @Operation(operationId = "askDishAssistant", summary = "Hỏi trợ lý AI", description = """
            Khách hỏi về món ăn, các quán quanh điểm giao hàng, đơn gần nhất của mình, cách dùng app, hoặc chào hỏi. Phần lớn câu được \
            trả lời ngay bằng luật từ dữ liệu của nền tảng: câu trả lời mẫu quản trị viên lưu, chào/cảm ơn, giới thiệu, nhắc lại câu đã \
            hỏi, đơn gần nhất, thông tin quán (giờ mở cửa, phí giao, đơn tối thiểu, khoảng cách, đánh giá), bài trợ giúp, món theo tên \
            hoặc theo ngân sách. Chỉ câu mơ hồ ("món gì nóng hổi", "rẻ hơn chút") mới hỏi mô hình ngôn ngữ chạy trên server của nền tảng \
            (Ollama, không gửi ra ngoài); câu trả lời của mô hình được dùng lại 30 phút cho cùng câu hỏi. Mô hình chậm, bận hay tắt thì \
            luật trả lời thay, không báo lỗi. Món gợi ý (0 đến 4) đều thuộc quán đang mở giao tới điểm đã gửi, trừ quán khách đã ẩn. \
            Server chỉ lưu câu hỏi (không kèm khách) để thống kê. Giới hạn 20 câu mỗi phút, 200 câu mỗi giờ.""")
    @ApiError(status = 400, code = "VALIDATION_FAILED", when = "Thiếu toạ độ, không có tin nhắn, hơn 12 tin, hoặc tin dài quá 500 ký tự.")
    @ApiError(status = 400, code = "INVALID_CONVERSATION", when = "Tin cuối không phải của khách, hoặc có tin rỗng.")
    @ApiError(status = 429, code = "TOO_MANY_REQUESTS", when = "Hỏi quá 20 câu một phút hoặc 200 câu một giờ.")
    @PostMapping("/chat")
    AssistantViews.Reply chat(CurrentPrincipal principal, @Valid @RequestBody AssistantRequests.Chat request) {
        var turns = request.messages().stream()
                .map(m -> new AssistantService.Turn(m.role() == AssistantRequests.Role.USER, m.text())).toList();
        var a = assistant.answer(principal.id(), turns, request.lat(), request.lng(), Instant.now());
        return new AssistantViews.Reply(a.reply(), a.dishes().stream().map(p -> new AssistantViews.Suggestion(p.dish(), p.shop())).toList(),
                a.outOfArea(), a.intent(), a.source(), a.link() == null ? null : new AssistantViews.Link(a.link().kind(), a.link().id(), a.link().label()));
    }
}
