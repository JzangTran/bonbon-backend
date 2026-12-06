/**
 * How people reach each other and get help: chat between customer and shop, the live order socket, notifications (in-app, push,
 * email), the help centre, support tickets, contact requests, reports of abuse and the administrators' lookup of orders and
 * customers. Notification only listens to events; no module depends on it.
 * <p>
 * Its parts (messaging, notification, support) are named interfaces: their top-level types are what other modules may use; their
 * sub-packages are internal to this module.
 */
@ApplicationModule(displayName = "Engagement")
package com.bonbon.backend.engagement;

import org.springframework.modulith.ApplicationModule;
