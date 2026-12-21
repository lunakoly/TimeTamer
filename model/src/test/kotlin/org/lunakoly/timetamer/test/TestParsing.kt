package org.lunakoly.timetamer.test

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import org.lunakoly.timetamer.parsing.CompositeTimerFinder
import org.lunakoly.timetamer.parsing.TimeFinder
import org.lunakoly.timetamer.parsing.en.EnglishTimeFinder
import org.lunakoly.timetamer.parsing.formatTime
import org.lunakoly.timetamer.parsing.ru.RussianTimeFinder
import org.lunakoly.timetamer.parsing.zone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TestParsing {
    fun String.assertParsing(timeFinder: TimeFinder, vararg expected: LocalTime?) {
        val filtered = expected.filterNotNull()
        val results = timeFinder.findTime(this)
        assertEquals(filtered.size, results.size)

        filtered.zip(results).forEach { (expected, actual) ->
            assertEquals(expected.formatTime(zone), actual.time.formatTime(zone))
            assertNull(actual.date)
        }
    }

    fun String.assertEnglish(expected: LocalTime?) = assertParsing(EnglishTimeFinder, expected)
    fun String.assertRussian(expected: LocalTime?) = assertParsing(RussianTimeFinder, expected)

    @Test
    fun testEnglish() {
        "3 am".assertEnglish(LocalTime(3, 0))
        "5 pm".assertEnglish(LocalTime(17, 0))
        "at 7:20".assertEnglish(LocalTime(19, 20))
        "20".assertEnglish(null)
        "at 2:00 am".assertEnglish(LocalTime(2, 0))
        "at 2.30 p,".assertEnglish(LocalTime(14, 30))
        "before 2.30".assertEnglish(LocalTime(14, 30))
        "after 2.30".assertEnglish(LocalTime(14, 30))
    }

    @Test
    fun testRussian() {
        "3 утра".assertRussian(LocalTime(3, 0))
        "5 дня".assertRussian(LocalTime(17, 0))
        "6 вечера".assertRussian(LocalTime(18, 0))
        "2 ночи".assertRussian(LocalTime(2, 0))
        "в 7".assertRussian(LocalTime(19, 0))
        "в 4.30".assertRussian(LocalTime(16, 30))
        "4".assertRussian(null)
        "утром в 2".assertRussian(LocalTime(2, 0))
        "днем в 3".assertRussian(LocalTime(15, 0))
        "вечером в 3:15".assertRussian(LocalTime(15, 15))
        "ночью в 1:15".assertRussian(LocalTime(1, 15))
        "после 1:15".assertRussian(LocalTime(13, 15))
        "до 1:15".assertRussian(LocalTime(13, 15))
    }

    @Test
    fun testIntermixed() {
        "3 am, в 3 вечера, ночью в 1".assertParsing(
            CompositeTimerFinder.WITH_ALL_LANGUAGES,
            LocalTime(3, 0),
            LocalTime(15, 0),
            LocalTime(1, 0),
        )
    }

    private val today = LocalDate(2026, 12, 1) // Tuesday

    private fun String.assertDated(finder: TimeFinder, date: LocalDate, time: LocalTime = LocalTime(17, 0)) {
        val result = finder.findTime(this, today).single()
        assertEquals(time, result.time, this)
        assertEquals(date, result.date, this)
        assertEquals(this, result.match.value)
    }

    @Test
    fun englishDateHints() {
        "Tomorrow at 5".assertDated(EnglishTimeFinder, LocalDate(2026, 12, 2))
        "5 pm yesterday".assertDated(EnglishTimeFinder, LocalDate(2026, 11, 30))
        "today, 17:00".assertDated(EnglishTimeFinder, today)
        "the day after tomorrow at 5".assertDated(EnglishTimeFinder, LocalDate(2026, 12, 3))
        "on Dec 10 at 5".assertDated(EnglishTimeFinder, LocalDate(2026, 12, 10))
        "5 pm on Dec 2nd".assertDated(EnglishTimeFinder, LocalDate(2026, 12, 2))
        "on January 1st at 5".assertDated(EnglishTimeFinder, LocalDate(2027, 1, 1))
        "at 5 on Friday".assertDated(EnglishTimeFinder, LocalDate(2026, 12, 4))
        "ON TUESDAY AT 5".assertDated(EnglishTimeFinder, LocalDate(2026, 12, 8))
    }

    @Test
    fun russianDateHints() {
        "Завтра в 5".assertDated(RussianTimeFinder, LocalDate(2026, 12, 2))
        "в 5 вчера".assertDated(RussianTimeFinder, LocalDate(2026, 11, 30))
        "сегодня в 5".assertDated(RussianTimeFinder, today)
        "ПОСЛЕЗАВТРА, вечером в 5".assertDated(RussianTimeFinder, LocalDate(2026, 12, 3))
        "17:00 послезавтра".assertDated(RussianTimeFinder, LocalDate(2026, 12, 3))
        "10 декабря в 5".assertDated(RussianTimeFinder, LocalDate(2026, 12, 10))
        "10 дек. в 5".assertDated(RussianTimeFinder, LocalDate(2026, 12, 10))
        "1 мая в 5".assertDated(RussianTimeFinder, LocalDate(2027, 5, 1))
        "в 5 1 сент.".assertDated(RussianTimeFinder, LocalDate(2027, 9, 1))
        "в 5 2-го декабря".assertDated(RussianTimeFinder, LocalDate(2026, 12, 2))
        "в пятницу в 5".assertDated(RussianTimeFinder, LocalDate(2026, 12, 4))
        "5 вечера во вторник".assertDated(RussianTimeFinder, LocalDate(2026, 12, 8))
    }

    @Test
    fun dateHintsWithRepeatedSpaces() {
        "10  декабря   в  5".assertDated(RussianTimeFinder, LocalDate(2026, 12, 10))
        "5  вечера   в  пятницу".assertDated(RussianTimeFinder, LocalDate(2026, 12, 4))
        "the  day  after  tomorrow   at  5".assertDated(EnglishTimeFinder, LocalDate(2026, 12, 3))
        "5  pm   on  Dec  2nd".assertDated(EnglishTimeFinder, LocalDate(2026, 12, 2))
    }

    @Test
    fun datesStayWithTheirOwnTimes() {
        val finder = CompositeTimerFinder.WITH_ALL_LANGUAGES
        val results = finder.findTime("tomorrow at 5, yesterday at 5, в 5 в пятницу и в 5", today)
        assertEquals(
            listOf(LocalDate(2026, 12, 2), LocalDate(2026, 11, 30), LocalDate(2026, 12, 4), null),
            results.map { it.date },
        )
        assertEquals(listOf("tomorrow at 5", "yesterday at 5", "в 5 в пятницу", "в 5"), results.map { it.match.value })

        val separated = finder.findTime("at 5, tomorrow at 6", today)
        assertEquals(listOf(null, LocalDate(2026, 12, 2)), separated.map { it.date })
        assertEquals(listOf("at 5", "tomorrow at 6"), separated.map { it.match.value })
    }

    @Test
    fun unrelatedNumbersLeaveTheHintForTheTimestamp() {
        val result = EnglishTimeFinder.findTime("room 2 tomorrow at 5", today).single()
        assertEquals("tomorrow at 5", result.match.value)
        assertEquals(LocalDate(2026, 12, 2), result.date)
    }

    @Test
    fun yearlessDates() {
        "Dec 1 at 5".assertDated(EnglishTimeFinder, today)
        "в 5 29 февраля".assertDated(RussianTimeFinder, LocalDate(2028, 2, 29))
        "at 5 on Feb 30".assertEnglish(LocalTime(17, 0))
        "31 апреля в 5".assertRussian(LocalTime(17, 0))
    }

    @Test
    fun datesAloneAndUnrelatedWords() {
        "on Dec 2nd and on Friday".assertEnglish(null)
        "послезавтра, 10 декабря".assertRussian(null)
        "at 5 tomorrowish".assertEnglish(LocalTime(17, 0))
        "в 5 завтрак".assertRussian(LocalTime(17, 0))
    }
}
