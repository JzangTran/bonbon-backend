/**
 * The seller's side of orders: the list of new and past orders, an order's detail, and moving it along
 * (confirm, reject, preparing, out for delivery, delivered, cancel). The orders themselves belong to
 * {@link com.bonbon.backend.commerce.order.services.ShopOrdersService}'s module.
 */
@NamedInterface("orderfulfillment")
package com.bonbon.backend.commerce.orderfulfillment;

import org.springframework.modulith.NamedInterface;
