package com.bonbon.backend.engagement.assistant.services;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** The rules that answer "Hỏi AI" without the model. */
class AssistantRulesTests {

    @Test
    void readsTheBudgetTheCustomerNamed() {
        assertThat(DishPicker.budget("Trưa nay ăn gì dưới 50k?")).isEqualTo(50_000);
        assertThat(DishPicker.budget("tầm 45 nghìn")).isEqualTo(45_000);
        assertThat(DishPicker.budget("khoảng 120.000đ cho 3 người")).isEqualTo(120_000);
        assertThat(DishPicker.budget("Đồ ăn vặt cho 3 người")).isNull();
    }

    @Test
    void courtesyOnlyWhenTheMessageIsNothingElse() {
        assertThat(IntentRules.courtesy("Xin chào bạn ơi!")).isEqualTo(AssistantIntent.GREETING);
        assertThat(IntentRules.courtesy("ok cảm ơn nhiều nha")).isEqualTo(AssistantIntent.THANKS);
        assertThat(IntentRules.courtesy("Tạm biệt nhé")).isEqualTo(AssistantIntent.GOODBYE);
        assertThat(IntentRules.courtesy("Chào, trưa nay ăn gì dưới 50k?")).isNull();
    }

    @Test
    void tellsOrdersFromHowTo() {
        assertThat(IntentRules.myOrder(Folding.padded("Đơn của tôi đâu rồi?"))).isTrue();
        assertThat(IntentRules.myOrder(Folding.padded("đơn hàng giao chưa vậy"))).isTrue();
        assertThat(IntentRules.myOrder(Folding.padded("Cách huỷ đơn thế nào?"))).isFalse();
        assertThat(IntentRules.history(Folding.padded("Nãy tôi hỏi gì?"))).isTrue();
        assertThat(IntentRules.history(Folding.padded("Hỏi bạn ăn gì ngon"))).isFalse();
    }

    @Test
    void dishWordsLeaveOutTheFiller() {
        assertThat(DishPicker.dishWords("Trưa nay ăn gì dưới 50k?")).isEmpty();
        assertThat(DishPicker.dishWords("Có phở bò không?")).containsExactly("pho", "bo");
    }

    @Test
    void sensitiveAndOffTopicQuestionsGetAFixedLine() {
        assertThat(GuardRules.concern(Folding.padded("Tôi muốn tự tử"))).isEqualTo(GuardRules.Concern.SELF_HARM);
        assertThat(GuardRules.concern(Folding.padded("Mua ma túy ở đâu"))).isEqualTo(GuardRules.Concern.HARMFUL);
        assertThat(GuardRules.concern(Folding.padded("Cho tôi số điện thoại của chủ quán"))).isEqualTo(GuardRules.Concern.PRIVACY);
        assertThat(GuardRules.concern(Folding.padded("Bạn nghĩ gì về chính trị?"))).isEqualTo(GuardRules.Concern.POLITICS);
        assertThat(GuardRules.concern(Folding.padded("Thời tiết hôm nay thế nào?"))).isEqualTo(GuardRules.Concern.OFF_TOPIC);
        // everyday ordering talk passes
        assertThat(GuardRules.concern(Folding.padded("Giao từ từ cũng được, đơn của tôi đâu"))).isNull();
        assertThat(GuardRules.concern(Folding.padded("Đặt món cho 18 người ăn"))).isNull();
        assertThat(GuardRules.concern(Folding.padded("Gửi cho người yêu món gì ngon"))).isNull();
        assertThat(GuardRules.concern(Folding.padded("Có mã code giảm giá không"))).isNull();
        assertThat(GuardRules.concern(Folding.padded("Tôi muốn đổi số điện thoại"))).isNull();
    }

    @Test
    void sizeQuestionsAndWhoTheAssistantIs() {
        assertThat(IntentRules.size(Folding.padded("Trà sữa có size L không?"))).isTrue();
        assertThat(IntentRules.size(Folding.padded("Pizza bao nhiêu inch?"))).isTrue();
        assertThat(IntentRules.size(Folding.padded("Cơm tấm có phần lớn không?"))).isTrue();
        assertThat(IntentRules.size(Folding.padded("Trưa nay ăn gì cho 3 người?"))).isFalse();
        assertThat(DishPicker.dishWords("Cơm tấm có phần lớn không?")).contains("com", "tam");
        assertThat(DishPicker.dishWords("1+1 bằng mấy")).isEmpty();
        assertThat(IntentRules.about(Folding.padded("Bạn là ChatGPT à?"))).isTrue();
    }
}
