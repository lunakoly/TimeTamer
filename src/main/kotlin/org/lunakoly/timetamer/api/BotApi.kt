package org.lunakoly.timetamer.api

import dev.inmo.tgbotapi.types.message.MarkdownParseMode
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.plus
import kotlinx.datetime.todayIn
import kotlinx.datetime.toInstant
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.upsert
import org.lunakoly.timetamer.api.ScheduleButton.DateMode
import org.lunakoly.timetamer.calendar.GoogleCalendar
import org.lunakoly.timetamer.calendar.SCHEDULER_EMAIL
import org.lunakoly.timetamer.db.ChatCalendarTable
import org.lunakoly.timetamer.db.ChatMemberTable
import org.lunakoly.timetamer.db.UserTable
import org.lunakoly.timetamer.db.chatEntryExists
import org.lunakoly.timetamer.db.userExists
import org.lunakoly.timetamer.parsing.CompositeTimerFinder
import org.lunakoly.timetamer.parsing.formatTime
import org.lunakoly.timetamer.parsing.toKotlinTimeZone
import java.io.IOException
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.time.Clock

private val translationDateFormat = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH)

internal const val DATE_RECOGNIZED_REACTION = "🤝"
internal const val EVENT_SCHEDULED_REACTION = "✍"

private const val CALENDAR_ACCESS_HELP =
    "I can't add events yet! In Google Calendar, share the calendar with $SCHEDULER_EMAIL " +
            "and choose “Make changes to events”."

class BotApi(
    val database: Database,
    private val calendar: GoogleCalendar,
    private val clock: Clock = Clock.System,
) {
    // A reply and a confirmation tap may arrive together for the same translation.
    private val dateLocks = Array(64) { Mutex() }
    private fun dateLock(chatId: Long) = dateLocks[Math.floorMod(chatId.hashCode(), dateLocks.size)]

    init {
        transaction(database) {
            SchemaUtils.create(UserTable)
            SchemaUtils.create(ChatMemberTable)
            SchemaUtils.create(ChatCalendarTable)
        }
    }

    suspend fun start(context: MessageContext) {
        context.reply(
            "Hey! What's your timezone?\n" +
                    "Use the *TZ identifier* column from " +
                    "[this Wikipedia table](https://en.wikipedia.org/wiki/List_of_tz_database_time_zones#List) " +
                    "as the reference",
            parseMode = MarkdownParseMode,
        )
    }

    suspend fun deleteMe(context: MessageContext) {
        val userExists = transaction(database) {
            val userExists = userExists(context.senderId)
            if (userExists) {
                UserTable.deleteWhere { UserTable.telegramUserId eq context.senderId }
            }
            userExists
        }

        val response = when (userExists) {
            true -> "Done! Send your timezone when you're ready!"
            false -> "I don't even know you anyway :)"
        }
        context.reply(response)
    }

    suspend fun onPrivateChatMessage(text: String, context: MessageContext) {
        if (text.toKotlinTimeZone() == null) {
            context.reply("Unknown timezone, try again. Example: Europe/Nicosia")
            return
        }

        transaction(database) {
            UserTable.upsert(UserTable.telegramUserId) {
                it[UserTable.telegramUserId] = context.senderId
                it[UserTable.timezone] = text
            }
        }

        context.reply("Done! Send another one to update or /delete_me to remove your data.")
    }

    enum class TranslateForMeRequestResult {
        SUCCESS,
        ALREADY_LISTENING,
        UNKNOWN_USER,
    }

    suspend fun translateTimeForMe(context: MessageContext) {
        val result = transaction(database) {
            val relatedChatId = context.chatId
            val notifiableUserId = context.senderId

            val userExists = userExists(notifiableUserId)
            val chatEntryExists = chatEntryExists(relatedChatId, notifiableUserId)

            when {
                chatEntryExists -> return@transaction TranslateForMeRequestResult.ALREADY_LISTENING
                !userExists -> return@transaction TranslateForMeRequestResult.UNKNOWN_USER
            }

            ChatMemberTable.insert {
                it[ChatMemberTable.chatId] = relatedChatId
                it[ChatMemberTable.notifiableMemberId] = notifiableUserId
            }

            TranslateForMeRequestResult.SUCCESS
        }

        val response = when (result) {
            TranslateForMeRequestResult.SUCCESS -> "Got it!"
            TranslateForMeRequestResult.ALREADY_LISTENING -> "Yep, you're already subscribed :)"
            TranslateForMeRequestResult.UNKNOWN_USER -> "First, send me your timezone in DM, then repeat the request :)"
        }
        context.reply(response)
    }

    enum class StopTranslatingForMeRequestResult {
        SUCCESS,
        NOT_LISTENING,
        UNKNOWN_USER,
    }

    suspend fun stopTranslatingTimeForMe(context: MessageContext) {
        val result = transaction(database) {
            val relatedChatId = context.chatId
            val notifiableUserId = context.senderId

            val userExists = userExists(notifiableUserId)
            val chatEntryExists = chatEntryExists(relatedChatId, notifiableUserId)

            when {
                !userExists -> return@transaction StopTranslatingForMeRequestResult.UNKNOWN_USER
                !chatEntryExists -> return@transaction StopTranslatingForMeRequestResult.NOT_LISTENING
            }

            ChatMemberTable.deleteWhere {
                (ChatMemberTable.chatId eq relatedChatId) and (ChatMemberTable.notifiableMemberId eq notifiableUserId)
            }

            StopTranslatingForMeRequestResult.SUCCESS
        }

        val response = when (result) {
            StopTranslatingForMeRequestResult.SUCCESS -> "Done!"
            StopTranslatingForMeRequestResult.UNKNOWN_USER -> "I don't even know you :)"
            StopTranslatingForMeRequestResult.NOT_LISTENING -> "You aren't subscribed to anything :)"
        }
        context.reply(response)
    }

    suspend fun setCalendar(calendarId: String, context: MessageContext) {
        if (!calendarId.matches(Regex("""[^@\s]+@[^@\s]+"""))) {
            context.reply("Send me the calendar ID like this: /set_calendar abc123@group.calendar.google.com")
            return
        }
        val writable = try {
            calendar.canWrite(calendarId)
        } catch (_: IOException) {
            context.reply("I couldn't check the calendar just now. Try again in a bit :)")
            return
        }
        if (!writable) {
            context.reply("$CALENDAR_ACCESS_HELP\nThen double-check the ID and send /set_calendar again :)")
            return
        }
        transaction(database) {
            ChatCalendarTable.upsert(ChatCalendarTable.chatId) {
                it[ChatCalendarTable.chatId] = context.chatId
                it[ChatCalendarTable.calendarId] = calendarId
            }
        }
        context.reply("Got it! Send /unset_calendar to disconnect.")
    }

    suspend fun unsetCalendar(context: MessageContext) {
        transaction(database) {
            ChatCalendarTable.deleteWhere { ChatCalendarTable.chatId eq context.chatId }
        }
        context.reply("Done! I won't add any more events to that calendar from this chat.")
    }

    enum class ScheduleResult(val message: String, val isError: Boolean = true) {
        SUCCESS("Done! I added a one-hour event to your calendar :)", false),
        ASK_DATE("Tap again to confirm, or reply to my translation with another date :)", false),
        REPLY_DATE("Reply to my translation with just one date, like “tomorrow” or “Dec 25” :)"),
        UNSET("First, send me /set_calendar followed by the calendar ID. Then send me the time again :)"),
        NO_ACCESS("$CALENDAR_ACCESS_HELP Then tap here again :)"),
        RESTORE_ACCESS("$CALENDAR_ACCESS_HELP Then reply with the date again :)"),
        FAILED("I couldn't add the event just now. Try again in a bit :)"),
    }

    private fun calendarIdForChat(chatId: Long): String? = transaction(database) {
        ChatCalendarTable.select(ChatCalendarTable.calendarId)
            .where { ChatCalendarTable.chatId eq chatId }
            .singleOrNull()?.get(ChatCalendarTable.calendarId)
    }

    suspend fun schedule(context: ScheduleContext, button: ScheduleButton): ScheduleResult =
        dateLock(context.chatId).withLock {
            val calendarId = calendarIdForChat(context.chatId)
            if (calendarId == null) {
                context.editButton(context.messageId, null)
                return@withLock ScheduleResult.UNSET
            }
            when (button) {
                is ScheduleButton.Dated -> addEvent(context, context.messageId, calendarId, button)
                is ScheduleButton.Undated -> scheduleUndated(context, calendarId, button)
            }
        }

    private suspend fun scheduleUndated(
        context: ScheduleContext,
        calendarId: String,
        button: ScheduleButton.Undated,
    ): ScheduleResult {
        val now = clock.now().toLocalDateTime(button.zone)
        val date = when (button.mode) {
            DateMode.ASK -> {
                val suggestion = if (button.time < now.time) DateMode.TOMORROW else DateMode.TODAY
                context.editButton(context.messageId, button.copy(mode = suggestion))
                return ScheduleResult.ASK_DATE
            }
            DateMode.TODAY -> now.date
            DateMode.TOMORROW -> now.date.plus(1, DateTimeUnit.DAY)
            DateMode.MISSING, DateMode.MULTIPLE, DateMode.RETRY -> return ScheduleResult.REPLY_DATE
            DateMode.NO_ACCESS -> return ScheduleResult.RESTORE_ACCESS
        }
        return addEvent(context, context.messageId, calendarId, button.on(date))
    }

    private suspend fun handleDateReply(text: String, context: MessageContext): Boolean {
        val replyTo = context.replyToId ?: return false
        return dateLock(context.chatId).withLock {
            val button = when (val original = context.repliedButton()) {
                null, is ScheduleButton.Dated -> return@withLock false
                is ScheduleButton.Undated -> original
            }
            if (button.mode == DateMode.ASK) return@withLock false

            val calendarId = calendarIdForChat(context.chatId)
            if (calendarId == null) {
                context.editButton(replyTo, null)
                context.reply(ScheduleResult.UNSET.message)
                return@withLock true
            }

            val today = clock.todayIn(button.zone)
            val dates = CompositeTimerFinder.WITH_ALL_LANGUAGES.findDates(text, today)
            if (dates.size != 1) {
                val prompt = if (dates.isEmpty()) DateMode.MISSING else DateMode.MULTIPLE
                context.editButton(replyTo, button.copy(mode = prompt))
                return@withLock true
            }

            val date = dates.single()
            context.reactOrReply(context.messageId, DATE_RECOGNIZED_REACTION, "Got it! I'll use $date :)")
            val result = addEvent(context, replyTo, calendarId, button.on(date))
            if (result.isError) {
                val prompt = if (result == ScheduleResult.NO_ACCESS) DateMode.NO_ACCESS else DateMode.RETRY
                context.editButton(replyTo, button.copy(mode = prompt))
            }
            true
        }
    }

    private suspend fun addEvent(
        context: ScheduleContext,
        messageId: Long,
        calendarId: String,
        button: ScheduleButton.Dated,
    ): ScheduleResult {
        val result = insertEvent(calendarId, button)
        if (result == ScheduleResult.SUCCESS) {
            context.editButton(messageId, null)
            context.reactOrReply(messageId, EVENT_SCHEDULED_REACTION, result.message)
        }
        return result
    }

    private suspend fun insertEvent(calendarId: String, button: ScheduleButton.Dated): ScheduleResult {
        return try {
            when (calendar.trySchedule(calendarId, button.eventId, button.start)) {
                true -> ScheduleResult.SUCCESS
                false -> ScheduleResult.NO_ACCESS
            }
        } catch (_: IOException) {
            ScheduleResult.FAILED
        }
    }

    suspend fun onGroupChatMessage(text: String, context: MessageContext) {
        if (handleDateReply(text, context)) return

        val senderTimeZone = transaction(database) {
            UserTable
                .select(UserTable.timezone)
                .where { UserTable.telegramUserId eq context.authorId }
                .singleOrNull()
                ?.get(UserTable.timezone)
        }
            ?.toKotlinTimeZone()
            ?: return

        val today = clock.todayIn(senderTimeZone)
        val times = CompositeTimerFinder.WITH_ALL_LANGUAGES.findTime(text, today)
        if (times.isEmpty()) return

        val participantTimeZones = transaction(database) {
            ChatMemberTable
                .join(
                    otherTable = UserTable,
                    joinType = JoinType.INNER,
                    onColumn = ChatMemberTable.notifiableMemberId,
                    otherColumn = UserTable.telegramUserId,
                )
                .select(ChatMemberTable.notifiableMemberId, UserTable.timezone)
                .where { ChatMemberTable.chatId eq context.chatId }
                .map { it[ChatMemberTable.notifiableMemberId] to it[UserTable.timezone] }
        }
            .filter { (userIdLong, _) ->
                context.isChatMember(userIdLong)
            }
            .mapNotNullTo(mutableSetOf()) { (_, timezone) -> timezone.toKotlinTimeZone() }

        val hasCalendar = calendarIdForChat(context.chatId) != null
        times.forEach { found ->
            val start = LocalDateTime(found.date ?: today, found.time).toInstant(senderTimeZone)
            val rendered = (participantTimeZones + senderTimeZone).joinToString("\n") {
                val local = start.toLocalDateTime(it)
                val time = "${it.id}: ${local.time.formatTime(it)}"
                if (found.date == null) time else "$time (${local.date.toJavaLocalDate().format(translationDateFormat)})"
            }
            val button = when {
                !hasCalendar -> null
                found.date == null -> ScheduleButton.Undated(found.time, senderTimeZone)
                else -> ScheduleButton.Dated(start)
            }
            context.reply(rendered, quote = found.match.value, scheduleButton = button)
        }
    }
}
