package org.lunakoly.timetamer.test

import dev.inmo.tgbotapi.types.message.MarkdownParseMode
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import org.jetbrains.exposed.v1.jdbc.Database
import org.lunakoly.timetamer.api.BotApi
import org.lunakoly.timetamer.api.BotApi.ScheduleResult
import org.lunakoly.timetamer.api.CalendarRetryButton
import org.lunakoly.timetamer.api.ACCEPT_REACTION
import org.lunakoly.timetamer.api.EVENT_SCHEDULED_REACTION
import org.lunakoly.timetamer.api.ScheduleButton
import org.lunakoly.timetamer.calendar.ACCESS_ROLE_FIELD
import org.lunakoly.timetamer.calendar.SCHEDULER_EMAIL
import org.lunakoly.timetamer.test.api.TestCalendarClient
import org.lunakoly.timetamer.test.api.TestChat
import org.lunakoly.timetamer.test.api.TestMessageContext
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
    private val button = ScheduleButton.Dated(clock.now())
    private val calendarId = "events@group.calendar.google.com"

    private suspend fun BotApi.tap(user: TestMessageContext, button: ScheduleButton): ScheduleResult {
        if (user.chat.messages.lastOrNull()?.scheduleButton != button) {
            user.chat.messages += TestChat.MessageRecord("Translation", null, button)
        }
        val id = user.chat.messages.size.toLong()
        return schedule(user.copy(messageId = id), assertNotNull(ScheduleButton.parse(button.callbackData)))
    }

    private suspend fun submitCalendar(id: String, sender: TestMessageContext = user) {
        bot.setCalendar(sender)
        val prompt = sender.chat.messages.size.toLong()
        bot.onGroupChatMessage(id, sender.copy(messageId = 99, replyToId = prompt))
    }

    private suspend fun connectCalendar() {
        google.respondWithAccessRole("writer")
        submitCalendar(calendarId)
        assertEquals(ACCEPT_REACTION, chat.reactions.remove(99L))
    }

    private suspend fun startDatePrompt(zone: String = "Asia/Tokyo"): Long {
        connectCalendar()
        bot.onPrivateChatMessage(zone, user)
        bot.onGroupChatMessage("at 5", user)
        val button = assertNotNull(chat.messages.last().scheduleButton)
        assertEquals(ScheduleResult.ASK_DATE, bot.tap(user, button))
        return chat.messages.size.toLong()
    }

    private fun assertSharingInstructions(message: String) {
        assertContains(message, SCHEDULER_EMAIL)
        assertContains(message, "Make changes to events")
    }

    @Test
    fun calendarSetupRecognizesRepliesToBothBotPromptsAfterRestart() = runBlocking {
        bot.setCalendar(user.copy(messageId = 40))
        val prompt = chat.messages.single()
        assertTrue(prompt.forceReply)
        assertEquals(40L, prompt.replyTo)
        assertContains(prompt.text, "Google Calendar ID")

        google.respondWithAccessRole("writer")
        bot.onGroupChatMessage(calendarId, user)
        bot.onGroupChatMessage(calendarId, user.copy(replyToId = 42))
        assertTrue(chat.reactions.isEmpty())
        assertEquals(1, chat.messages.size)

        val restarted = BotApi(database, google.calendar, clock)
        restarted.onGroupChatMessage("tomorrow at 5", user.copy(messageId = 41, replyToId = 1))
        val retry = chat.messages.last()
        assertTrue(retry.forceReply)
        assertEquals(41L, retry.replyTo)
        assertContains(retry.text, "valid calendar ID")
        assertContains(retry.text, "abc123@group.calendar.google.com")

        restarted.onGroupChatMessage("  $calendarId  ", user.copy(messageId = 43, replyToId = 2))
        assertEquals(mapOf(43L to ACCEPT_REACTION), chat.reactions)
        assertEquals(2, chat.messages.size)
        assertContains(google.request.url, calendarId)

        restarted.start(user)
        restarted.onGroupChatMessage("other@example.org", user.copy(messageId = 44, replyToId = 3))
        google.respond(200)
        assertEquals(ScheduleResult.SUCCESS, restarted.tap(user, button))
        assertContains(google.request.url, calendarId)
    }

    @Test
    fun invalidIdsKeepPromptingAndDoNotTriggerTimeTranslations() = runBlocking {
        bot.onPrivateChatMessage("UTC", user)
        bot.setCalendar(user)
        for (text in listOf("", "tomorrow at 5", "events@group", "https://example.org/$calendarId", "a@b@c.com")) {
            val prompt = chat.messages.size
            bot.onGroupChatMessage(text, user.copy(replyToId = prompt.toLong()))
            assertEquals(prompt + 1, chat.messages.size)
            assertTrue(chat.messages.last().forceReply)
            assertContains(chat.messages.last().text, "valid calendar ID")
        }
        assertTrue(chat.reactions.isEmpty())
    }

    @Test
    fun registrationFallsBackToConfirmingTheIdReply() = runBlocking {
        chat.allowReactions = false
        google.respondWithAccessRole("writer")
        submitCalendar(calendarId)

        assertTrue(chat.reactions.isEmpty())
        assertEquals(99L, chat.messages.last().replyTo)
        assertEquals(MarkdownParseMode, chat.messages.last().parseMode)
        assertEquals("$ACCEPT_REACTION Done! Send `/unset_calendar` to disconnect.", chat.messages.last().text)
    }

    @Test
    fun unsetCalendarRepliesToTheCommandWhenReactionsAreDisabled() = runBlocking {
        connectCalendar()
        chat.allowReactions = false

        bot.unsetCalendar(user.copy(messageId = 100))

        assertTrue(chat.reactions.isEmpty())
        assertEquals(100L, chat.messages.last().replyTo)
        assertEquals(
            "$ACCEPT_REACTION Done! I won't add any more events to that calendar from this chat.",
            chat.messages.last().text,
        )
        assertEquals(ScheduleResult.UNSET, bot.tap(user, button))
    }

    @Test
    fun retryRechecksTheOriginalIdAndEditsTheSameMessageUntilConnected() = runBlocking {
        val longId = "a".repeat(64) + "@group.calendar.google.com"
        google.respond(404)
        submitCalendar(longId)
        val retry = user.copy(messageId = chat.messages.size.toLong())
        assertSharingInstructions(chat.messages.last().text)
        assertEquals(CalendarRetryButton.RETRY, chat.messages.last().button)
        assertTrue(CalendarRetryButton.DATA.encodeToByteArray().size <= 64)

        val restarted = BotApi(database, google.calendar, clock)
        assertEquals(99L, chat.messages.last().replyTo)
        for (code in listOf(403, 403, 500, 403)) {
            google.respond(code)
            assertNotNull(restarted.retryCalendar(retry, longId))
            val label = assertNotNull(chat.messages.last().button).text
            assertContains(label, if (code == 403) "no access" else "failed")
            assertContains(label, "Tap to retry")
            if (code == 403) assertSharingInstructions(chat.messages.last().text)
            assertContains(google.request.url, longId)
        }

        google.respondWithAccessRole("writer")
        assertEquals("Done!", restarted.retryCalendar(retry, longId))
        assertEquals(2, chat.messages.size)
        assertEquals("Done!", chat.messages.last().text)
        assertNull(chat.messages.last().button)

        google.respond(200)
        assertEquals(ScheduleResult.SUCCESS, restarted.tap(user, button))
        assertContains(google.request.url, longId)
    }

    @Test
    fun retryRequiresAValidOriginalReply() = runBlocking {
        google.respond(403)
        submitCalendar(calendarId)
        val retry = user.copy(messageId = chat.messages.size.toLong())

        google.respondWithAccessRole("writer")
        assertNull(bot.retryCalendar(retry, null))
        assertNull(bot.retryCalendar(retry, "no longer an ID"))
        assertEquals(ScheduleResult.UNSET, bot.tap(user, button))
    }

    @Test
    fun readOnlyCalendarCannotReplaceTheCurrentOne() = runBlocking {
        connectCalendar()
        assertEquals("GET", google.method)
        assertContains(google.request.url, "fields=$ACCESS_ROLE_FIELD")

        for (role in listOf("reader", "freeBusyReader", "none", "unknown")) {
            chat.messages.clear()
            google.respondWithAccessRole(role)

            submitCalendar("read@example.org")

            assertContains(google.request.url, "read@example.org")
            assertSharingInstructions(chat.messages.last().text)
        }

        google.respond(200)
        assertEquals(ScheduleResult.SUCCESS, bot.tap(user, button))
        assertContains(google.request.url, calendarId)
    }

    @Test
    fun failedAccessCheckLeavesTheChatUnconfigured() = runBlocking {
        for (code in listOf(403, 404, 500)) {
            google.respond(code)
            submitCalendar(calendarId)

            assertEquals(ScheduleResult.UNSET, bot.tap(user, button))
        }
    }

    @Test
    fun eachChatKeepsItsOwnCalendarAfterRestart() = runBlocking {
        connectCalendar()
        val other = TestChat(-200L).addUser(user.senderId)
        assertEquals(ScheduleResult.UNSET, bot.tap(other, button))

        google.respondWithAccessRole("owner")
        submitCalendar("other@example.org", other)
        val restarted = BotApi(database, google.calendar)

        restarted.unsetCalendar(user)
        assertEquals(ScheduleResult.UNSET, restarted.tap(user, button))

        google.respond(200)
        assertEquals(ScheduleResult.SUCCESS, restarted.tap(other, button))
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

        val buttons = chat.messages.mapNotNull { it.scheduleButton as? ScheduleButton.Dated }
        assertEquals(2, buttons.size)
        assertEquals(Instant.parse("2026-12-21T01:15:00Z"), buttons.first().start)
        assertEquals(Instant.parse("2026-12-22T14:30:00Z"), buttons.last().start)
    }

    @Test
    fun undatedTimesRequireASecondTapForToday() = runBlocking {
        connectCalendar()
        bot.onPrivateChatMessage("Asia/Tokyo", user)
        bot.onGroupChatMessage("at 5", user)

        val button = assertNotNull(chat.messages.last().scheduleButton)
        assertEquals(ScheduleResult.ASK_DATE, bot.tap(user, button))
        assertEquals("GET", google.method)
        val confirm = assertNotNull(chat.messages.last().scheduleButton)
        assertEquals("Today?", confirm.text)
        assertEquals(button.eventId, confirm.eventId)

        google.respond(200)
        assertEquals(ScheduleResult.SUCCESS, bot.tap(user, confirm))
        assertNull(chat.messages.last().scheduleButton)
        assertEquals(EVENT_SCHEDULED_REACTION, chat.reactions[chat.messages.size.toLong()])
        assertEquals(Instant.parse("2026-12-21T08:00:00Z").toEpochMilliseconds(), google.event.start.dateTime.value)
    }

    @Test
    fun pastTimeSuggestsTomorrowInTheAuthorsTimeZone() = runBlocking {
        connectCalendar()
        bot.onPrivateChatMessage("Asia/Tokyo", user)
        bot.onGroupChatMessage("at 8 am", user)

        bot.tap(user, assertNotNull(chat.messages.last().scheduleButton))
        val confirm = assertNotNull(chat.messages.last().scheduleButton)
        assertEquals("Tomorrow?", confirm.text)
        assertEquals("GET", google.method)

        google.respond(200)
        assertEquals(ScheduleResult.SUCCESS, bot.tap(user, confirm))
        val expected = Instant.parse("2026-12-21T23:00:00Z")
        assertEquals(expected.toEpochMilliseconds(), google.event.start.dateTime.value)
    }

    @Test
    fun multipleDatesRequireOneUnambiguousReply() = runBlocking {
        val translation = startDatePrompt("UTC")

        val reply = user.copy(messageId = 50, replyToId = translation)
        for (text in listOf("today or tomorrow", "завтра или 2027-01-03", "2027-02-01 or 2027-02-02")) {
            bot.onGroupChatMessage(text, reply)
            assertEquals(translation, chat.messages.size.toLong())
            val prompt = assertNotNull(chat.messages.last().scheduleButton)
            assertContains(prompt.text, "just one date")
            assertEquals(ScheduleResult.REPLY_DATE, bot.tap(user, prompt))
        }
        assertEquals("GET", google.method)
        assertTrue(chat.reactions.isEmpty())

        google.respond(200)
        bot.onGroupChatMessage("today", reply.copy(messageId = 51))
        assertEquals(Instant.parse("2026-12-20T17:00:00Z").toEpochMilliseconds(), google.event.start.dateTime.value)
        assertEquals(EVENT_SCHEDULED_REACTION, chat.reactions[translation])
    }

    @Test
    fun todayIsResolvedWhenConfirmedEvenAfterMidnight() = runBlocking {
        connectCalendar()
        bot.onPrivateChatMessage("UTC", user)
        bot.onGroupChatMessage("at 23:55", user)
        bot.tap(user, assertNotNull(chat.messages.last().scheduleButton))

        val afterMidnight = object : Clock {
            override fun now() = clock.now() + 1.hours
        }
        val restarted = BotApi(database, google.calendar, afterMidnight)
        google.respond(200)
        restarted.tap(user, assertNotNull(chat.messages.last().scheduleButton))

        val expected = Instant.parse("2026-12-21T23:55:00Z")
        assertEquals(expected.toEpochMilliseconds(), google.event.start.dateTime.value)
    }

    @Test
    fun replyUsesOriginalWallTimeAcrossDaylightSavingChanges() = runBlocking {
        connectCalendar()
        bot.onPrivateChatMessage("Europe/Nicosia", user)
        bot.onGroupChatMessage("at 5", user)
        val translation = chat.messages.size.toLong()
        val button = assertNotNull(chat.messages.last().scheduleButton)
        bot.tap(user, button)

        val other = chat.addUser(2L).copy(messageId = 50, replyToId = translation)
        google.respond(200)
        BotApi(database, google.calendar, clock).onGroupChatMessage("Let's do June 1", other)

        val expected = Instant.parse("2027-06-01T14:00:00Z")
        assertEquals(expected.toEpochMilliseconds(), google.event.start.dateTime.value)
        assertEquals(button.eventId, google.event.id)
        assertNull(chat.messages.last().scheduleButton)
        assertEquals(
            mapOf(50L to ACCEPT_REACTION, translation to EVENT_SCHEDULED_REACTION),
            chat.reactions,
        )
    }

    @Test
    fun unrecognizedDateCanBeRetriedOnTheSameTranslationAfterRestart() = runBlocking {
        val translation = startDatePrompt()

        bot.onGroupChatMessage("February 30", user.copy(messageId = 50, replyToId = translation))
        assertEquals("GET", google.method)
        assertTrue(chat.reactions.isEmpty())
        assertEquals(translation, chat.messages.size.toLong())
        val prompt = assertNotNull(chat.messages.last().scheduleButton)
        assertContains(prompt.text, "Which day?")
        assertEquals(ScheduleResult.REPLY_DATE, bot.tap(user, prompt))

        google.respond(200)
        val restarted = BotApi(database, google.calendar, clock)
        restarted.onGroupChatMessage("послезавтра", user.copy(messageId = 51, replyToId = translation))
        val expected = Instant.parse("2026-12-23T08:00:00Z")
        assertEquals(expected.toEpochMilliseconds(), google.event.start.dateTime.value)
        assertEquals(
            mapOf(51L to ACCEPT_REACTION, translation to EVENT_SCHEDULED_REACTION),
            chat.reactions,
        )
        assertEquals(translation, chat.messages.size.toLong())
        assertNull(chat.messages.last().scheduleButton)
    }

    @Test
    fun restrictedReactionsFallBackToRepliesOnTheRelevantMessages() = runBlocking {
        val translation = startDatePrompt()
        chat.allowReactions = false
        google.respond(200)
        bot.onGroupChatMessage("tomorrow", user.copy(messageId = 50, replyToId = translation))

        assertTrue(chat.reactions.isEmpty())
        assertEquals("POST", google.method)
        assertNull(chat.messages[translation.toInt() - 1].scheduleButton)
        val (recognized, scheduled) = chat.messages.drop(translation.toInt())
        assertNull(recognized.parseMode)
        assertNull(scheduled.parseMode)
        assertEquals(50L, recognized.replyTo)
        assertContains(recognized.text, "2026-12-22")
        assertEquals(translation, scheduled.replyTo)
        assertContains(scheduled.text, ScheduleResult.SUCCESS.message)
    }

    @Test
    fun onlyRepliesToPendingTranslationsAreUsed() = runBlocking {
        connectCalendar()
        bot.onPrivateChatMessage("Asia/Tokyo", user)
        bot.onGroupChatMessage("at 5", user)
        val translation = chat.messages.size.toLong()
        val reply = user.copy(messageId = 42, replyToId = translation)
        bot.onGroupChatMessage("tomorrow", reply)
        assertEquals("GET", google.method)

        bot.tap(user, assertNotNull(chat.messages.last().scheduleButton))
        bot.onGroupChatMessage("tomorrow", reply.copy(replyToId = 999))
        bot.onGroupChatMessage("tomorrow", reply.copy(replyToId = null))
        assertEquals("GET", google.method)
        assertTrue(chat.reactions.isEmpty())
    }

    @Test
    fun accessErrorOnDateReplyOffersHelpOnTheOriginalButton() = runBlocking {
        val translation = startDatePrompt()
        val reply = user.copy(messageId = 42, replyToId = translation)
        google.respond(403)
        bot.onGroupChatMessage("2027-01-03", reply)
        assertEquals(translation, chat.messages.size.toLong())
        val help = assertNotNull(chat.messages.last().scheduleButton)
        assertContains(help.text, "Tap for help")
        val instructions = bot.tap(user, help)
        assertSharingInstructions(instructions.message)
        assertTrue(instructions.message.length <= 200)
        assertEquals(ACCEPT_REACTION, chat.reactions[42L])
        assertNull(chat.reactions[translation])

        google.respond(200)
        bot.onGroupChatMessage("2027-01-03", reply.copy(messageId = 43))
        assertEquals(EVENT_SCHEDULED_REACTION, chat.reactions[translation])
        assertNull(chat.messages.last().scheduleButton)
    }

    @Test
    fun temporaryFailureAsksForTheDateAgainOnTheSameButton() = runBlocking {
        val translation = startDatePrompt()
        val reply = user.copy(messageId = 50, replyToId = translation)

        google.respond(500)
        bot.onGroupChatMessage("tomorrow", reply)
        val id = google.event.id
        assertEquals(translation, chat.messages.size.toLong())
        val retry = assertNotNull(chat.messages.last().scheduleButton)
        assertContains(retry.text, "Reply with the date again")
        assertEquals(ScheduleResult.REPLY_DATE, bot.tap(user, retry))

        google.respond(200)
        bot.onGroupChatMessage("tomorrow", reply.copy(messageId = 51))
        assertEquals(id, google.event.id)
        assertNull(chat.messages.last().scheduleButton)
        assertEquals(EVENT_SCHEDULED_REACTION, chat.reactions[translation])
    }

    @Test
    fun replyingAfterCalendarDisconnectClearsThePrompt() = runBlocking {
        val translation = startDatePrompt()
        bot.unsetCalendar(user.copy(messageId = 49))
        assertEquals(translation, chat.messages.size.toLong())

        bot.onGroupChatMessage("tomorrow", user.copy(messageId = 50, replyToId = translation))

        assertEquals("GET", google.method)
        assertEquals(mapOf(49L to ACCEPT_REACTION), chat.reactions)
        assertNull(chat.messages[translation.toInt() - 1].scheduleButton)
        assertContains(chat.messages.last().text, "/set_calendar")
    }

    @Test
    fun twoTranslationsAcceptIndependentDates() = runBlocking {
        connectCalendar()
        bot.onPrivateChatMessage("Asia/Tokyo", user)
        bot.onGroupChatMessage("at 4 and at 6", user)
        val second = chat.messages.size.toLong()
        val first = second - 1

        fun buttonAt(id: Long) = assertNotNull(chat.messages[id.toInt() - 1].scheduleButton)
        bot.schedule(user.copy(messageId = first), buttonAt(first))
        bot.onGroupChatMessage("tomorrow", user.copy(messageId = 50, replyToId = second))
        assertTrue(chat.reactions.isEmpty())
        bot.schedule(user.copy(messageId = second), buttonAt(second))

        google.respond(200)
        bot.onGroupChatMessage("tomorrow", user.copy(messageId = 51, replyToId = first))
        assertEquals(Instant.parse("2026-12-22T07:00:00Z").toEpochMilliseconds(), google.event.start.dateTime.value)

        google.respond(200)
        assertEquals(ScheduleResult.SUCCESS, bot.schedule(user.copy(messageId = second), buttonAt(second)))
        assertEquals(Instant.parse("2026-12-21T09:00:00Z").toEpochMilliseconds(), google.event.start.dateTime.value)
    }

    @Test
    fun callbackFitsTelegramAndPreservesTheEventId() {
        assertEquals(button, ScheduleButton.parse(button.callbackData))
        val longestZone = TimeZone.of("America/Argentina/ComodRivadavia")
        for (mode in ScheduleButton.DateMode.entries) {
            val original = ScheduleButton.Undated(LocalTime(23, 55), longestZone, mode)
            assertTrue(original.callbackData.encodeToByteArray().size <= 64)
            assertEquals(original, ScheduleButton.parse(original.callbackData))
        }
        assertNull(ScheduleButton.parse("schedule:invalid"))
    }

    @Test
    fun schedulesOneHourFromTheTranslatedTime() = runBlocking {
        google.respondWithAccessRole("writerWithoutPrivateAccess")
        submitCalendar(calendarId)
        bot.onPrivateChatMessage("Asia/Tokyo", user)
        bot.onGroupChatMessage("послезавтра в 11:30 вечера", user)
        val translated = assertNotNull(chat.messages.last().scheduleButton)

        google.respond(200)
        val result = bot.tap(user, translated)

        assertEquals(ScheduleResult.SUCCESS, result)
        assertEquals("POST", google.method)
        assertNull(chat.messages.last().scheduleButton)
        assertEquals(EVENT_SCHEDULED_REACTION, chat.reactions[chat.messages.size.toLong()])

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

        val result = bot.tap(user, button)

        assertEquals(ScheduleResult.NO_ACCESS, result)
        assertSharingInstructions(result.message)
        assertTrue(result.message.length <= 200)
    }

    @Test
    fun retryUsesTheSameGoogleEventId() = runBlocking {
        connectCalendar()

        google.respond(500)
        assertEquals(ScheduleResult.FAILED, bot.tap(user, button))
        assertEquals(button.eventId, google.event.id)

        google.respond(409)
        assertEquals(ScheduleResult.SUCCESS, bot.tap(user, button))
        assertEquals(button.eventId, google.event.id)
    }
}
