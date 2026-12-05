/**
 * Technical code shared by every module (configuration, security, errors, persistence helpers).
 * No business logic lives here.
 */
@ApplicationModule(displayName = "Shared", type = ApplicationModule.Type.OPEN)
package com.bonbon.backend.shared;

import org.springframework.modulith.ApplicationModule;
