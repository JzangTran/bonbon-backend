/**
 * Payments: one row per order whatever the method, the bank-transfer payment attempts behind an online order, the SePay
 * webhook that confirms a transfer and the refund requests (flows/payment/). The order module reaches this
 * module through {@link com.bonbon.backend.commerce.order.services.OnlinePayments}; this module never calls the order module back,
 * it publishes {@link com.bonbon.backend.commerce.order.events.PaymentConfirmed} for the order to react to.
 */
package com.bonbon.backend.commerce.payment;

import com.bonbon.backend.commerce.order.events.PaymentConfirmed;

import com.bonbon.backend.commerce.order.services.OnlinePayments;
