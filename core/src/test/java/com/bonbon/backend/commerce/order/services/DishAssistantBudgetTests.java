package com.bonbon.backend.commerce.order.services;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class DishAssistantBudgetTests {

    @Test
    void readsTheBudgetTheCustomerNamed() {
        assertThat(DishAssistantService.budget("trua nay an gi duoi 50k?")).isEqualTo(50_000);
        assertThat(DishAssistantService.budget("tam 45 nghin")).isEqualTo(45_000);
        assertThat(DishAssistantService.budget("khoang 120.000d cho 3 nguoi")).isEqualTo(120_000);
        assertThat(DishAssistantService.budget("do an vat cho 3 nguoi")).isNull();
    }
}
