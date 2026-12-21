package org.lunakoly.timetamer.parsing.ru

import kotlinx.datetime.LocalTime
import org.lunakoly.timetamer.parsing.DateHints
import org.lunakoly.timetamer.parsing.RegexBasedTimeFinder
import org.lunakoly.timetamer.parsing.formatTime
import org.lunakoly.timetamer.parsing.zone
import java.time.DayOfWeek
import java.time.Month

private val russianMonths = listOf(
    "января", "февраля", "марта", "апреля", "мая", "июня",
    "июля", "августа", "сентября", "октября", "ноября", "декабря",
).zip(Month.entries).toMap()

object RussianTimeFinder : RegexBasedTimeFinder(
    prefixPattern = """(?:(?<period>утром|дн[её]м|вечером|ночью)\s+)?(?:в|до|после)""",
    suffixPattern = "утра|дня|вечера|ночи",
    dates = DateHints(
        offsets = mapOf("позавчера" to -2, "вчера" to -1, "сегодня" to 0, "завтра" to 1, "послезавтра" to 2),
        weekdays = mapOf(
            "понедельник" to DayOfWeek.MONDAY, "вторник" to DayOfWeek.TUESDAY,
            "среду" to DayOfWeek.WEDNESDAY, "среда" to DayOfWeek.WEDNESDAY,
            "четверг" to DayOfWeek.THURSDAY,
            "пятницу" to DayOfWeek.FRIDAY, "пятница" to DayOfWeek.FRIDAY,
            "субботу" to DayOfWeek.SATURDAY, "суббота" to DayOfWeek.SATURDAY,
            "воскресенье" to DayOfWeek.SUNDAY,
        ),
        weekdayPrefix = """(?:во?\s+)?""",
        months = russianMonths + russianMonths.mapKeys { (name, _) -> name.take(3) } +
                mapOf("май" to Month.MAY, "сент" to Month.SEPTEMBER),
        monthDayPattern = { month, day -> """(?:на\s+)?$day(?:-го)?\s+$month\.?""" },
    ),
) {
    override fun isMorning(match: MatchResult): Boolean {
        val period = match.groups["period"]?.value?.lowercase()
        val suffix = match.groups["suffix"]?.value?.lowercase()
        return period == "утром" || period == "ночью" || suffix == "утра" || suffix == "ночи"
    }

    override fun message(match: MatchResult, time: LocalTime): String = when {
        match.groups["period"] != null && match.groups["suffix"] != null ->
            "Не понял, но пусть будет: " + time.formatTime(zone)
        else -> "По-православному: " + time.formatTime(zone)
    }
}
