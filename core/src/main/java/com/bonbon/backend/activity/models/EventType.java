package com.bonbon.backend.activity.models;

/** The kinds of activity the app reports, and which fields each needs (checked in {@code ActivityService}). */
public enum EventType {
    /** The app came to the foreground. */
    APP_OPEN,
    /** A search was run: {@code query}, optionally {@code resultCount}. */
    SEARCH,
    /** A display category was opened: {@code categoryId}. */
    CATEGORY_OPEN,
    /** A list was shown: {@code surface} and {@code items} (what was on screen, in order). */
    IMPRESSION,
    /** A shop page was opened: {@code shopId}. */
    SHOP_VIEW,
    /** A dish was opened: {@code dishId} and {@code shopId}. */
    DISH_VIEW,
    /** A dish went into the cart: {@code dishId}, {@code shopId}, {@code quantity}. */
    CART_ADD,
    /** A dish came out of the cart: {@code dishId}, {@code shopId}, {@code quantity}. */
    CART_REMOVE,
    /** The customer opened checkout: {@code shopId}. */
    CHECKOUT_START
}
