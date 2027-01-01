package com.hydratorrent.torrent.engine

object DownloadScheduler {
    /**
     * Determines whether [currentHour] falls within the time window from [startHour] to [endHour].
     * Supports both same-day intervals (e.g. 8 to 22) and overnight intervals (e.g. 23 to 7).
     */
    fun isInsideWindow(currentHour: Int, startHour: Int, endHour: Int): Boolean {
        require(currentHour in 0..23) { "currentHour must be between 0 and 23" }
        require(startHour in 0..23) { "startHour must be between 0 and 23" }
        require(endHour in 0..23) { "endHour must be between 0 and 23" }

        return if (startHour <= endHour) {
            currentHour in startHour until endHour
        } else {
            // Window wraps around midnight (e.g., 22:00 to 06:00)
            currentHour >= startHour || currentHour < endHour
        }
    }

    /**
     * Returns the next hour (0..23) at which the schedule state changes, or null if disabled/constant.
     */
    fun nextBoundaryHour(enabled: Boolean, currentHour: Int, startHour: Int, endHour: Int): Int? {
        if (!enabled || startHour == endHour) return null
        return if (isInsideWindow(currentHour, startHour, endHour)) endHour else startHour
    }

    /**
     * Produces a clear human-readable description of the active speed schedule rule.
     */
    fun describeActiveRule(enabled: Boolean, currentHour: Int, startHour: Int, endHour: Int): String {
        if (!enabled) return "Schedule off — using global speed limit"
        if (startHour == endHour) return "Schedule enabled (empty window) — using global limit"
        return if (isInsideWindow(currentHour, startHour, endHour)) {
            "Scheduled limit active until ${"%02d:00".format(endHour)}"
        } else {
            "Global limit active — schedule starts at ${"%02d:00".format(startHour)}"
        }
    }
}
