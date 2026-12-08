package com.bonbon.backend.engagement.assistant.controller;

import java.util.List;
import java.util.UUID;

import com.bonbon.backend.engagement.assistant.dto.AssistantRequests;
import com.bonbon.backend.engagement.assistant.services.AssistantRecordsService;
import com.bonbon.backend.shared.openapi.ApiError;
import com.bonbon.backend.shared.openapi.ApiTags;
import com.bonbon.backend.shared.security.CurrentPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** What customers ask "Hỏi AI", and the answers administrators save for frequent questions. */
@Tag(name = ApiTags.ADMIN_ASSISTANT, description = "Khách hỏi trợ lý Hỏi AI những gì, trả lời bằng cách nào, nhanh chậm ra sao; câu trả lời mẫu cho câu hỏi hay gặp.")
@RestController
@RequestMapping("/api/assistant")
class AssistantAdminController {

    private final AssistantRecordsService records;

    AssistantAdminController(AssistantRecordsService records) {
        this.records = records;
    }

    @Operation(operationId = "assistantUsage", summary = "Thống kê câu hỏi Hỏi AI", description = """
            Trong {days} ngày gần nhất (1 đến 90, mặc định 7): tổng số câu hỏi, thời gian trả lời trung bình và phân vị 90 (ms), số câu \
            theo loại (chào hỏi, món, quán, đơn, trợ giúp...) và theo nguồn trả lời (mẫu, luật, dùng lại, mô hình, luật thay mô hình), \
            số câu mỗi ngày (giờ Việt Nam), và 30 câu hỏi hay gặp nhất (gộp câu giống nhau khi bỏ dấu, hoa thường, dấu câu) kèm đã có \
            câu trả lời mẫu chưa. Không có thông tin khách nào.""")
    @ApiError(status = 400, code = "INVALID_RANGE", when = "Số ngày ngoài 1 đến 90.")
    @PreAuthorize("hasAuthority('platform-stats:read')")
    @GetMapping("/usage")
    AssistantRecordsService.Usage usage(@RequestParam(defaultValue = "7") int days) {
        return records.usage(days);
    }

    @Operation(operationId = "listAssistantSavedAnswers", summary = "Danh sách câu trả lời mẫu", description = "Mọi câu trả lời mẫu của Hỏi AI, câu mới sửa trước, kèm câu hỏi gốc và lúc sửa.")
    @PreAuthorize("hasAuthority('help-center:write')")
    @GetMapping("/saved-answers")
    List<AssistantRecordsService.SavedAnswer> savedAnswers() {
        return records.savedAnswers();
    }

    @Operation(operationId = "saveAssistantAnswer", summary = "Lưu câu trả lời mẫu", description = """
            Khi khách hỏi đúng câu này (so khớp không dấu, không phân biệt hoa thường, bỏ dấu câu), trợ lý đưa nguyên văn câu trả lời \
            ngay, không qua luật hay mô hình. Câu hỏi đã có câu trả lời mẫu thì thay bằng câu mới.""")
    @ApiError(status = 400, code = "VALIDATION_FAILED", when = "Câu hỏi trống hoặc quá 200 ký tự, câu trả lời trống hoặc quá 1000 ký tự.")
    @ApiError(status = 400, code = "INVALID_QUESTION", when = "Câu hỏi không có chữ hay số nào.")
    @PreAuthorize("hasAuthority('help-center:write')")
    @PutMapping("/saved-answers")
    AssistantRecordsService.SavedAnswer save(CurrentPrincipal principal, @Valid @RequestBody AssistantRequests.SaveAnswer request) {
        return records.save(principal.id(), request.question(), request.answer());
    }

    @Operation(operationId = "deleteAssistantSavedAnswer", summary = "Xoá câu trả lời mẫu", description = "Từ đó câu hỏi này lại được trả lời bằng luật hoặc mô hình như mọi câu khác.")
    @ApiError(status = 404, code = "SAVED_ANSWER_NOT_FOUND", when = "Không có câu trả lời mẫu này.")
    @PreAuthorize("hasAuthority('help-center:write')")
    @DeleteMapping("/saved-answers/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable UUID id) {
        records.deleteSaved(id);
    }
}
