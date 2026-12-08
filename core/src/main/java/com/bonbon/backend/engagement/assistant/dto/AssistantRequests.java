package com.bonbon.backend.engagement.assistant.dto;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public final class AssistantRequests {

    private AssistantRequests() {
    }

    @Schema(name = "AssistantChatRequest", description = "Cả cuộc trò chuyện (app giữ, server không lưu), tin cuối là của khách, cùng điểm giao hàng.")
    public record Chat(
            @Schema(description = "Tối đa 12 tin, cũ trước.") @NotEmpty @Size(max = 12) List<@Valid Turn> messages,
            @Schema(description = "Vĩ độ điểm giao hàng.") @NotNull @DecimalMin("-90") @DecimalMax("90") Double lat,
            @Schema(description = "Kinh độ điểm giao hàng.") @NotNull @DecimalMin("-180") @DecimalMax("180") Double lng) {
    }

    @Schema(name = "AssistantTurn")
    public record Turn(
            @Schema(description = "USER là khách, ASSISTANT là trợ lý.") @NotNull Role role,
            @Schema(description = "Nội dung, tối đa 500 ký tự.") @NotBlank @Size(max = 500) String text) {
    }

    public enum Role { USER, ASSISTANT }

    @Schema(name = "AssistantSavedAnswerRequest", description = "Câu trả lời mẫu cho một câu hỏi hay gặp; câu hỏi so khớp không dấu, không phân biệt hoa thường, bỏ dấu câu.")
    public record SaveAnswer(
            @Schema(description = "Câu hỏi, tối đa 200 ký tự.") @NotBlank @Size(max = 200) String question,
            @Schema(description = "Câu trả lời trợ lý sẽ đưa nguyên văn, tối đa 1000 ký tự.") @NotBlank @Size(max = 1000) String answer) {
    }
}
