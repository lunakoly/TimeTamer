package org.lunakoly.timetamer.api

import java.util.UUID
import kotlin.time.Instant

data class ScheduleButton(
    val start: Instant,
    val eventId: String = UUID.randomUUID().toString().replace("-", ""),
) {
    // Fits Telegram's 64-byte limit and survives restarts without storing every translation.
    val callbackData: String get() = "schedule:${start.epochSeconds}:$eventId"

    companion object {
        private val pattern = Regex("""schedule:(\d{1,12}):([a-f0-9]{32})""")

        fun parse(data: String): ScheduleButton? {
            val (_, seconds, id) = pattern.matchEntire(data)?.groupValues ?: return null
            return ScheduleButton(Instant.fromEpochSeconds(seconds.toLong()), id)
        }
    }
}
