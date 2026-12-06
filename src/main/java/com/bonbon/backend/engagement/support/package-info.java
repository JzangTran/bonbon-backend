/**
 * Helping people and settling what they report (flows/support/). For now the administrators' lookup of orders and
 * customers with masked contact details, and the audit trail of every search, opening and reveal. Reads other modules
 * only through their lookup interfaces: {@link com.bonbon.backend.commerce.order.services.AdminOrdersService},
 * {@link com.bonbon.backend.commerce.payment.services.PaymentLookupService}, {@link com.bonbon.backend.commerce.merchantperformance.services.OrderCaseLookupService},
 * {@link com.bonbon.backend.engagement.support.services.ConversationLookup} and {@link com.bonbon.backend.identity.authentication.services.CustomerDirectoryService}.
 */
package com.bonbon.backend.engagement.support;
