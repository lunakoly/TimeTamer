package org.lunakoly.timetamer.api

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import org.lunakoly.timetamer.parsing.toKotlinTimeZone
import java.util.Base64
import java.util.UUID
import kotlin.time.Instant

sealed interface ScheduleButton {
    val eventId: String
    val text: String get() = "Schedule in Google Calendar"
    val callbackData: String

    data class Dated(val start: Instant, override val eventId: String = newId()) : ScheduleButton {
        override val callbackData get() = "schedule:${start.epochSeconds}:$eventId"
    }

    enum class DateMode(val code: String, val label: String?) {
        ASK("a", null),
        TODAY("t", "Today?"),
        TOMORROW("n", "Tomorrow?"),
        MISSING("d", "Which day? Reply with a date :)"),
        MULTIPLE("m", "Please reply with just one date :)"),
        NO_ACCESS("p", "I need calendar access. Tap for help"),
        RETRY("r", "Couldn't schedule. Reply with the date again"),
    }

    data class Undated(
        val time: LocalTime,
        val zone: TimeZone,
        val mode: DateMode = DateMode.ASK,
        override val eventId: String = newId(),
    ) : ScheduleButton {
        override val text get() = mode.label ?: super.text

        // 32 bytes for the prefix, mode, HH:mm and unpadded UUID, leaving 32 for the zone ID.
        override val callbackData: String get() {
            val id = Base64.getUrlEncoder().withoutPadding().encodeToString(eventId.hexToByteArray())
            return "s:${mode.code}$time:$id:${zone.id}"
        }

        fun on(date: LocalDate) = Dated(LocalDateTime(date, time).toInstant(zone), eventId)
    }

    companion object {
        private fun newId() = UUID.randomUUID().toString().replace("-", "")
        private val dated = Regex("""schedule:(\d{1,12}):([a-f0-9]{32})""")
        private val undated = Regex("""s:(.)(\d{2}:\d{2}):([\w-]{22}):(.{1,32})""")

        fun parse(data: String): ScheduleButton? {
            dated.matchEntire(data)?.destructured?.let { (seconds, id) ->
                return Dated(Instant.fromEpochSeconds(seconds.toLong()), id)
            }
            val (code, time, id, zone) = undated.matchEntire(data)?.destructured ?: return null
            return Undated(
                LocalTime.Formats.ISO.parseOrNull(time) ?: return null,
                zone.toKotlinTimeZone() ?: return null,
                DateMode.entries.find { it.code == code } ?: return null,
                Base64.getUrlDecoder().decode(id).toHexString(),
            )
        }
    }
}
