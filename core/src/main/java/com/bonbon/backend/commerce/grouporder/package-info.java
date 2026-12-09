/**
 * Group orders (đặt nhóm): several customers fill one shared cart from one shop, the host places it as a single order and pays it
 * (flows/order/group-order.md). The cart is its own thing; the order module only learns "this order came from a cart" through
 * {@link com.bonbon.backend.commerce.order.services.OrderService#placeGroup}.
 */
package com.bonbon.backend.commerce.grouporder;
