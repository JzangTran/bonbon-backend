package com.bonbon.backend.engagement.assistant.dto;

import java.util.List;
import java.util.UUID;

import com.bonbon.backend.engagement.assistant.services.AssistantIntent;
import com.bonbon.backend.engagement.assistant.services.AssistantService;
import com.bonbon.backend.engagement.assistant.services.AssistantSource;
import com.bonbon.backend.marketplace.merchant.services.ShopCatalogService;
import io.swagger.v3.oas.annotations.media.Schema;

public final class AssistantViews {

    private AssistantViews() {
    }

    @Schema(name = "AssistantChatReply", description = "Câu trả lời của trợ lý, các món nó gợi ý (món nào cũng đặt được ở quán giao tới điểm đã gửi) và chỗ nên mở tiếp.")
    public record Reply(
            @Schema(description = "Câu trả lời, tiếng Việt.") String reply,
            @Schema(description = "0 đến 4 món gợi ý, mỗi món kèm quán của nó.") List<Suggestion> dishes,
            @Schema(description = "Không quán nào giao tới điểm này, nên không có gợi ý.") boolean outOfArea,
            @Schema(description = "Câu hỏi thuộc loại nào.") AssistantIntent intent,
            @Schema(description = "Câu trả lời lấy từ đâu: SAVED câu trả lời mẫu, RULE luật, CACHE câu trả lời trước đó, MODEL mô hình, FALLBACK luật khi mô hình chậm hoặc lỗi.") AssistantSource source,
            @Schema(description = "Chỗ nên mở tiếp (quán, đơn của khách, bài trợ giúp); vắng khi không có.") Link link) {
    }

    @Schema(name = "AssistantSuggestion")
    public record Suggestion(ShopCatalogService.FeedDish dish, ShopCatalogService.Shop shop) {
    }

    @Schema(name = "AssistantLink")
    public record Link(
            @Schema(description = "SHOP: id quán; ORDER: id đơn của khách; HELP_ARTICLE: id bài trợ giúp.") AssistantService.LinkKind kind,
            UUID id,
            @Schema(description = "Chữ trên nút, vd \"Xem quán\".") String label) {
    }
}
