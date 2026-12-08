package com.bonbon.backend.commerce.order.controller;

import java.time.Instant;

import com.bonbon.backend.commerce.order.dto.AssistantRequests;
import com.bonbon.backend.commerce.order.dto.AssistantViews;
import com.bonbon.backend.commerce.order.services.DishAssistantService;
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

/** "Hỏi AI": dish suggestions from a local language model, only among dishes that deliver to the customer. */
@Tag(name = ApiTags.CUSTOMER_BROWSE)
@RestController
@RequestMapping("/api/assistant")
@PreAuthorize("hasAuthority('order:create')")
class AssistantController {

    private final DishAssistantService assistant;

    AssistantController(DishAssistantService assistant) {
        this.assistant = assistant;
    }

    @Operation(operationId = "askDishAssistant", summary = "Hỏi trợ lý AI gợi ý món", description = """
            Khách nói muốn ăn gì (vd "trưa nay ăn gì dưới 50k"), trợ lý chọn 1 đến 4 món trong các quán giao tới điểm đã gửi \
            (các quán đang mở ở trang chủ, trừ quán khách đã ẩn). Trợ lý không chọn được món nào (câu hỏi ngoài chuyện ăn uống, hay không món nào hợp) thì trả một câu cố định, không có món. Mô hình ngôn ngữ chạy trên server của nền tảng \
            (Ollama), không gửi cuộc trò chuyện ra ngoài; server không lưu cuộc trò chuyện, app gửi lại cả đoạn mỗi lần hỏi. \
            Món mô hình tự bịa bị bỏ, nên mọi món trả về đều đặt được. Giới hạn 10 câu mỗi phút, 60 câu mỗi giờ.""")
    @ApiError(status = 400, code = "VALIDATION_FAILED", when = "Thiếu toạ độ, không có tin nhắn, hơn 12 tin, hoặc tin dài quá 500 ký tự.")
    @ApiError(status = 400, code = "INVALID_CONVERSATION", when = "Tin cuối không phải của khách, hoặc có tin rỗng.")
    @ApiError(status = 429, code = "TOO_MANY_REQUESTS", when = "Hỏi quá 10 câu một phút hoặc 60 câu một giờ.")
    @ApiError(status = 503, code = "ASSISTANT_UNAVAILABLE", when = "Mô hình đang tắt, đang bận trả lời người khác, quá chậm hoặc trả lời hỏng.")
    @PostMapping("/chat")
    AssistantViews.Reply chat(CurrentPrincipal principal, @Valid @RequestBody AssistantRequests.Chat request) {
        var turns = request.messages().stream()
                .map(m -> new DishAssistantService.Turn(m.role() == AssistantRequests.Role.USER, m.text())).toList();
        var answer = assistant.answer(principal.id(), turns, request.lat(), request.lng(), Instant.now());
        return new AssistantViews.Reply(answer.reply(),
                answer.dishes().stream().map(p -> new AssistantViews.Suggestion(p.dish(), p.shop())).toList(), answer.outOfArea());
    }
}
