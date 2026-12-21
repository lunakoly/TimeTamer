package org.lunakoly.timetamer.parsing

import kotlinx.datetime.LocalDate
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toKotlinLocalDate
import java.time.DayOfWeek
import java.time.Month
import java.time.MonthDay
import java.time.temporal.TemporalAdjusters.next

class DateHints(
    private val offsets: Map<String, Int>,
    private val weekdays: Map<String, DayOfWeek>,
    private val months: Map<String, Month>,
    private val weekdayPrefix: String,
    private val monthDayPattern: (month: String, day: String) -> String,
) {
    private val standalone = Regex("""(?U)\b${pattern("before")}(?!\w)""", RegexOption.IGNORE_CASE)

    fun findDates(input: String, today: LocalDate): List<LocalDate> =
        standalone.findAll(input).mapNotNull { resolve(it, today) }.toList()

    // The JVM requires unique group names for the two positions in the same regex.
    fun pattern(position: String): String {
        val relative = """(?<${position}Relative>${offsets.keys.joinToString("|")})""".replace(" ", """\s+""")
        val weekday = """$weekdayPrefix(?<${position}Weekday>${weekdays.keys.joinToString("|")})"""
        val month = """(?<${position}Month>${months.keys.joinToString("|")})"""
        val day = """(?<${position}Day>\d{1,2})"""
        return """(?<$position>$relative|$weekday|${monthDayPattern(month, day)})"""
    }

    fun resolve(match: MatchResult, today: LocalDate): LocalDate? {
        val position = when {
            match.groups["before"] != null -> "before"
            match.groups["after"] != null -> "after"
            else -> return null
        }
        val reference = today.toJavaLocalDate()
        match.groups["${position}Relative"]?.let {
            val name = it.value.lowercase().replace(Regex("""\s+"""), " ")
            return reference.plusDays(offsets.getValue(name).toLong()).toKotlinLocalDate()
        }
        match.groups["${position}Weekday"]?.let {
            return reference.with(next(weekdays.getValue(it.value.lowercase()))).toKotlinLocalDate()
        }

        val monthName = match.groups["${position}Month"]?.value
        val day = match.groups["${position}Day"]?.value?.toInt()
        if (monthName == null || day == null) {
            error("Unhandled date hint in '${match.value}'")
        }
        val month = months.getValue(monthName.lowercase())
        if (day !in 1..month.maxLength()) return null

        // A yearless date may still be today. Skip non-leap years for February 29.
        val target = MonthDay.of(month, day)
        var year = reference.year
        if (target < MonthDay.from(reference)) year++
        while (!target.isValidYear(year)) year++
        return target.atYear(year).toKotlinLocalDate()
    }
}
