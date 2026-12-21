package org.lunakoly.timetamer.parsing

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.todayIn
import kotlin.time.Clock

data class TimeWithMessage(
    val time: LocalTime,
    val message: String,
    val match: MatchResult,
    val date: LocalDate? = null,
)

interface TimeFinder {
    fun findTime(input: String, today: LocalDate = Clock.System.todayIn(zone)): List<TimeWithMessage>
    fun findDates(input: String, today: LocalDate = Clock.System.todayIn(zone)): List<LocalDate>
}

abstract class RegexBasedTimeFinder(
    prefixPattern: String,
    suffixPattern: String,
    private val dates: DateHints,
) : TimeFinder {
    // Without a prefix, require minutes or a suffix so a stray number can't consume a date.
    private val withoutPrefix = """\d{1,2}(?:[:.]\d{2}|\s*(?:$suffixPattern)\b)"""
    private val timePattern = """(?:(?<prefix>$prefixPattern)\s*|(?=$withoutPrefix))""" +
            """(?<hour>\d{1,2})(?:[:.](?<minute>\d{2}))?(?:\s*(?<suffix>$suffixPattern))?"""
    private val pattern = Regex(
        """(?U)\b(?:${dates.pattern("before")},?\s+)?$timePattern(?:\s+${dates.pattern("after")})?(?!\w)""",
        RegexOption.IGNORE_CASE,
    )

    protected abstract fun isMorning(match: MatchResult): Boolean
    protected abstract fun message(match: MatchResult, time: LocalTime): String

    override fun findDates(input: String, today: LocalDate) = dates.findDates(input, today)

    private fun parseTime(match: MatchResult, hasDate: Boolean): LocalTime? {
        val groups = match.groups
        val hour = groups["hour"]!!.value.toInt()
        val minute = groups["minute"]?.value?.toInt()
        val bare = groups["prefix"] == null && groups["suffix"] == null
        if (bare && (!hasDate || minute == null)) return null
        if (hour > 23 || (minute ?: 0) > 59) return null

        val corrected = when {
            bare || hour !in 1..12 -> hour
            isMorning(match) -> hour % 12
            else -> hour % 12 + 12
        }
        return LocalTime(corrected, minute ?: 0)
    }

    override fun findTime(input: String, today: LocalDate): List<TimeWithMessage> =
        pattern.findAll(input).mapNotNull { match ->
            val date = dates.resolve(match, today)
            val time = parseTime(match, date != null) ?: return@mapNotNull null
            TimeWithMessage(time, message(match, time), match, date)
        }.toList()
}

class CompositeTimerFinder(val timeFinders: List<TimeFinder>) : TimeFinder {
    private val isoDate = Regex("""\b\d{4}-\d{2}-\d{2}\b""")

    override fun findDates(input: String, today: LocalDate): List<LocalDate> {
        val isoDates = isoDate.findAll(input).mapNotNull { LocalDate.Formats.ISO.parseOrNull(it.value) }
        return (timeFinders.flatMap { it.findDates(input, today) } + isoDates).distinct()
    }

    override fun findTime(input: String, today: LocalDate): List<TimeWithMessage> =
        timeFinders.flatMap { it.findTime(input, today) }
            .distinctBy { it.date to it.time }
            .sortedBy { it.match.range.first }

    companion object {
        val WITH_ALL_LANGUAGES = CompositeTimerFinder(
            timeFinders = listOf(
                org.lunakoly.timetamer.parsing.ru.RussianTimeFinder,
                org.lunakoly.timetamer.parsing.en.EnglishTimeFinder,
            )
        )
    }
}
