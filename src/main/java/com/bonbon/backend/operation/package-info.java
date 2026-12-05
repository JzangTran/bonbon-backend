/**
 * Running the platform and reading its figures: the oldest app version still served, maintenance mode, the health of the system,
 * a shop's revenue and best sellers, and the platform's overview, revenue by shop and user growth. The figures only read what
 * the other modules own.
 * <p>
 * Its parts (appconfig, ops, statistics, platformstatistics) are named interfaces: their top-level types are what other modules may use; their
 * sub-packages are internal to this module.
 */
@ApplicationModule(displayName = "Operation")
package com.bonbon.backend.operation;

import org.springframework.modulith.ApplicationModule;
