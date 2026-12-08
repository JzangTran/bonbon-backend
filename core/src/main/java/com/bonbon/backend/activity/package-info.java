/**
 * What customers do in the app (searches, what they were shown, shops and dishes they opened, cart changes), recorded for the insight
 * service, which reads {@code activity.events} to learn when people look for what and to order lists for them. Core only stores the
 * events; insight, behind core and never reached by the apps, does the analysis. No other module depends on this one.
 */
@ApplicationModule(displayName = "Activity")
package com.bonbon.backend.activity;

import org.springframework.modulith.ApplicationModule;
