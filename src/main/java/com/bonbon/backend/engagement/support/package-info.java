/**
 * Helping people and settling what they report (flows/support/). For now the administrators' lookup of orders and
 * customers with masked contact details, and the audit trail of every search, opening and reveal. Reads other modules
 * only through their lookup interfaces: {@link com.bonbon.backend.commerce.order.AdminOrders},
 * {@link com.bonbon.backend.commerce.payment.PaymentLookup}, {@link com.bonbon.backend.commerce.shopperformance.OrderCaseLookup},
 * {@link com.bonbon.backend.engagement.support.ConversationLookup} and {@link com.bonbon.backend.identity.authentication.CustomerDirectory}.
 */
@NamedInterface("support")
package com.bonbon.backend.engagement.support;

import org.springframework.modulith.NamedInterface;
