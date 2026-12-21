package org.lunakoly.timetamer.parsing.en

import kotlinx.datetime.LocalTime
import org.lunakoly.timetamer.parsing.DateHints
import org.lunakoly.timetamer.parsing.RegexBasedTimeFinder
import org.lunakoly.timetamer.parsing.formatTime
import org.lunakoly.timetamer.parsing.zone
import java.time.DayOfWeek
import java.time.Month

object EnglishTimeFinder : RegexBasedTimeFinder(
    prefixPattern = "at|before|after",
    suffixPattern = "am|pm",
    dates = DateHints(
        offsets = mapOf(
            "the day before yesterday" to -2, "day before yesterday" to -2,
            "yesterday" to -1, "today" to 0, "tomorrow" to 1,
            "the day after tomorrow" to 2, "day after tomorrow" to 2,
        ),
        weekdays = DayOfWeek.entries.associateBy { it.name.lowercase() },
        weekdayPrefix = """(?:on\s+)?""",
        months = Month.entries.associateBy { it.name.lowercase() } +
                Month.entries.associateBy { it.name.take(3).lowercase() } + ("sept" to Month.SEPTEMBER),
        monthDayPattern = { month, day -> """(?:on\s+)?$month\.?\s+$day(?:st|nd|rd|th)?""" },
    ),
) {
    override fun isMorning(match: MatchResult) = match.groups["suffix"]?.value.equals("am", ignoreCase = true)

    override fun message(match: MatchResult, time: LocalTime) = "That is: " + time.formatTime(zone)
}
