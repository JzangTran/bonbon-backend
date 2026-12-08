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
}
