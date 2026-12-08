package com.bonbon.backend.shared.settings;

/** Implemented by operation.appconfig, read by any module (shared so that reading it adds no module dependency). Whether announced maintenance is under way right now (a level other than NONE, inside its start and end time). */
public interface MaintenanceState {

    boolean active();
}
