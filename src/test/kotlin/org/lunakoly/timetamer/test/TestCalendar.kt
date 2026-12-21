package org.lunakoly.timetamer.test

import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.jdbc.Database
import org.lunakoly.timetamer.api.BotApi
import org.lunakoly.timetamer.api.BotApi.ScheduleResult
import org.lunakoly.timetamer.api.ScheduleButton
import org.lunakoly.timetamer.calendar.ACCESS_ROLE_FIELD
import org.lunakoly.timetamer.calendar.SCHEDULER_EMAIL
import org.lunakoly.timetamer.test.api.TestCalendarClient
import org.lunakoly.timetamer.test.api.TestChat
import org.lunakoly.timetamer.test.api.addUser
import org.lunakoly.timetamer.test.api.asForwardedFrom
import kotlin.io.path.createTempFile
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

class TestCalendar {
    private val clock = object : Clock {
        override fun now() = Instant.parse("2026-12-20T23:30:00Z")
    }

    private val google = TestCalendarClient()
    private val database = Database.connect("jdbc:sqlite:${createTempFile(suffix = ".db")}")
    private val bot = BotApi(database, google.calendar, clock)

    private val chat = TestChat(-100L)
    private val user = chat.addUser(1L)
    private val button = ScheduleButton(clock.now())
    private val calendarId = "events@group.calendar.google.com"

    private suspend fun connectCalendar() {
        google.respondWithAccessRole("writer")
        bot.setCalendar(calendarId, user)
    }

    private fun assertSharingInstructions(message: String) {
        assertContains(message, SCHEDULER_EMAIL)
        assertContains(message, "Make changes to events")
    }

    @Test
    fun missingIdShowsAnExample() = runBlocking {
        bot.setCalendar("", user)

        assertContains(chat.messages.last().text, "/set_calendar abc123@group.calendar.google.com")
    }

    @Test
    fun readOnlyCalendarCannotReplaceTheCurrentOne() = runBlocking {
        connectCalendar()
        assertEquals("GET", google.method)
        assertContains(google.request.url, "fields=$ACCESS_ROLE_FIELD")

        for (role in listOf("reader", "freeBusyReader", "none", "unknown")) {
            chat.messages.clear()
            google.respondWithAccessRole(role)

            bot.setCalendar("read@example.org", user)

            assertContains(google.request.url, "read@example.org")
            assertSharingInstructions(chat.messages.single().text)
        }

        google.respond(200)
        assertEquals(ScheduleResult.SUCCESS, bot.schedule(chat.chatId, button))
        assertContains(google.request.url, calendarId)
    }

    @Test
    fun failedAccessCheckLeavesTheChatUnconfigured() = runBlocking {
        for (code in listOf(403, 404, 500)) {
            google.respond(code)
            bot.setCalendar(calendarId, user)

            assertEquals(ScheduleResult.UNSET, bot.schedule(chat.chatId, button))
        }
    }

    @Test
    fun eachChatKeepsItsOwnCalendarAfterRestart() = runBlocking {
        connectCalendar()
        val other = TestChat(-200L).addUser(user.senderId)
        assertEquals(ScheduleResult.UNSET, bot.schedule(other.chatId, button))

        google.respondWithAccessRole("owner")
        bot.setCalendar("other@example.org", other)
        val restarted = BotApi(database, google.calendar)

        restarted.unsetCalendar(user)
        assertEquals(ScheduleResult.UNSET, restarted.schedule(chat.chatId, button))

        google.respond(200)
        assertEquals(ScheduleResult.SUCCESS, restarted.schedule(other.chatId, button))
        assertContains(google.request.url, "other@example.org")
    }

    @Test
    fun translationsOnlyOfferSchedulingWhileCalendarIsConnected() = runBlocking {
        bot.onPrivateChatMessage("Asia/Tokyo", user)

        bot.onGroupChatMessage("at 4", user)
        val original = chat.messages.last()
        assertEquals("at 4", original.quote)
        assertNull(original.scheduleButton)

        connectCalendar()
        bot.onGroupChatMessage("at 4", user)
        assertNotNull(chat.messages.last().scheduleButton)

        bot.unsetCalendar(user)
        bot.onGroupChatMessage("at 4", user)
        assertEquals(original, chat.messages.last())
    }

    @Test
    fun eachButtonKeepsTheOriginalAuthorsLocalDateAndTime() = runBlocking {
        connectCalendar()
        val author = chat.addUser(2L)
        bot.onPrivateChatMessage("Asia/Tokyo", author)
        bot.onPrivateChatMessage("America/New_York", user)

        bot.onGroupChatMessage("today at 10:15 am and at 11:30 pm tomorrow", user.asForwardedFrom(author.senderId))

        val buttons = chat.messages.mapNotNull { it.scheduleButton }
        assertEquals(2, buttons.size)
        assertEquals(Instant.parse("2026-12-21T01:15:00Z"), buttons.first().start)
        assertEquals(Instant.parse("2026-12-22T14:30:00Z"), buttons.last().start)
    }

    @Test
    fun undatedTimesScheduleOnTheAuthorsLocalDay() = runBlocking {
        connectCalendar()
        bot.onPrivateChatMessage("Asia/Tokyo", user)
        bot.onGroupChatMessage("at 5", user)

        val button = assertNotNull(chat.messages.last().scheduleButton)
        val parsed = assertNotNull(ScheduleButton.parse(button.callbackData))
        google.respond(200)
        assertEquals(ScheduleResult.SUCCESS, bot.schedule(chat.chatId, parsed))
        assertEquals(Instant.parse("2026-12-21T08:00:00Z").toEpochMilliseconds(), google.event.start.dateTime.value)
    }

    @Test
    fun callbackFitsTelegramAndPreservesTheEventId() {
        val data = button.callbackData

        assertTrue(data.length <= 64)
        assertEquals(button, ScheduleButton.parse(data))
        assertNull(ScheduleButton.parse("schedule:invalid"))
    }

    @Test
    fun schedulesOneHourFromTheTranslatedTime() = runBlocking {
        google.respondWithAccessRole("writerWithoutPrivateAccess")
        bot.setCalendar(calendarId, user)
        bot.onPrivateChatMessage("Asia/Tokyo", user)
        bot.onGroupChatMessage("послезавтра в 11:30 вечера", user)
        val translated = assertNotNull(chat.messages.last().scheduleButton)

        google.respond(200)
        val result = bot.schedule(chat.chatId, translated)

        assertEquals(ScheduleResult.SUCCESS, result)
        assertEquals("POST", google.method)

        val event = google.event
        assertEquals("Event", event.summary)
        assertEquals("Scheduled by Time Tamer.", event.description)
        val start = Instant.parse("2026-12-23T14:30:00Z")
        assertEquals(start.toEpochMilliseconds(), event.start.dateTime.value)
        assertEquals((start + 1.hours).toEpochMilliseconds(), event.end.dateTime.value)
    }

    @Test
    fun revokedAccessExplainsHowToRestoreIt() = runBlocking {
        connectCalendar()
        google.respond(403)

        val result = bot.schedule(chat.chatId, button)

        assertEquals(ScheduleResult.NO_ACCESS, result)
        assertSharingInstructions(result.message)
        assertTrue(result.message.length <= 200)
    }

    @Test
    fun retryUsesTheSameGoogleEventId() = runBlocking {
        connectCalendar()

        google.respond(500)
        assertEquals(ScheduleResult.FAILED, bot.schedule(chat.chatId, button))
        assertEquals(button.eventId, google.event.id)

        google.respond(409)
        assertEquals(ScheduleResult.SUCCESS, bot.schedule(chat.chatId, button))
        assertEquals(button.eventId, google.event.id)
    }
}
