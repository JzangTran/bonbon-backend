package com.bonbon.backend.commerce.order.dto;

import java.util.List;

import com.bonbon.backend.marketplace.merchant.services.ShopCatalogService;
import io.swagger.v3.oas.annotations.media.Schema;

public final class AssistantViews {

    private AssistantViews() {
    }

    @Schema(name = "AssistantChatReply", description = "Câu trả lời của trợ lý và các món nó gợi ý, món nào cũng đặt được ở quán giao tới điểm đã gửi.")
    public record Reply(
            @Schema(description = "Câu trả lời, tiếng Việt.") String reply,
            @Schema(description = "0 đến 4 món gợi ý, mỗi món kèm quán của nó.") List<Suggestion> dishes,
            @Schema(description = "Không quán nào giao tới điểm này, nên không có gợi ý.") boolean outOfArea) {
    }

    @Schema(name = "AssistantSuggestion")
    public record Suggestion(ShopCatalogService.FeedDish dish, ShopCatalogService.Shop shop) {
    }
}
