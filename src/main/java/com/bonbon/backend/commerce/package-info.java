/**
 * Buying and paying: placing an order at the prices of the moment, the shop confirming, preparing and delivering it, cancelling,
 * reviews, what happens when an order goes wrong (cases, faults, penalties), payments and refunds, commission rates, the
 * append-only ledger of each shop, payouts and statements.
 * <p>
 * Its parts (order, orderfulfillment, merchantperformance, payment, settlement) are named interfaces: their top-level types are what other modules may use; their
 * sub-packages are internal to this module.
 */
@ApplicationModule(displayName = "Commerce")
package com.bonbon.backend.commerce;

import org.springframework.modulith.ApplicationModule;
