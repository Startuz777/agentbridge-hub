package com.ridmark.agentbridgehub.data

/**
 * Data class for hub preferences (persisted via DataStore in later commits).
 *
 * Values are stored in app-private DataStore; no secrets in repo.
 */
data class HubPreferences(
    val updateIntervalMinutes: Int = 15,
    val thresholdPercent: Double = 5.0,
    val monitoringEnabled: Boolean = false
)