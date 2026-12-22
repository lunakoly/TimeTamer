package org.lunakoly.timetamer.api

import dev.inmo.tgbotapi.types.location.Location
import dev.inmo.tgbotapi.types.location.StaticLocation
import dev.inmo.tgbotapi.types.message.MarkdownParseMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.plus
import kotlinx.datetime.todayIn
import kotlinx.datetime.toInstant
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toLocalDateTime
import net.iakovlev.timeshape.TimeZoneEngine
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
private val timeZoneEngine by lazy { TimeZoneEngine.initialize() }

internal const val ACCEPT_REACTION = "🤝"
internal const val EVENT_SCHEDULED_REACTION = "✍"

private val calendarIdPattern = Regex("""[^@\s/:<>]+@(?:[\w-]+\.)+[\w-]+""")
private const val CALENDAR_PROMPT =
    "Paste your Google Calendar ID here. You can find it under Settings → Integrate calendar."
internal const val CALENDAR_ID_EXAMPLE = "abc123@group.calendar.google.com"
private const val INVALID_CALENDAR_PROMPT = "Please paste a valid calendar ID, like $CALENDAR_ID_EXAMPLE."

private const val CALENDAR_ACCESS_HELP =
    "I can't add events yet! In Google Calendar, share the calendar with $SCHEDULER_EMAIL " +
            "and choose “Make changes to events”."

class BotApi(
    val database: Database,
    private val calendar: GoogleCalendar,
    private val clock: Clock = Clock.System,
) {
    // Serialize calendar changes, replies and button taps for the same chat.
    private val calendarLocks = Array(64) { Mutex() }
    private fun calendarLock(chatId: Long) = calendarLocks[Math.floorMod(chatId.hashCode(), calendarLocks.size)]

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
                    "Send a one-time location so I can detect it, or type a *TZ identifier* like Asia/Tokyo.\n" +
                    "[See the full list](https://en.wikipedia.org/wiki/List_of_tz_database_time_zones#List)",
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
            context.reply("Unknown timezone. Send a TZ identifier like Asia/Tokyo or a one-time location.")
            return
        }
        saveTimezone(text, context)
    }

    suspend fun onPrivateChatLocation(location: Location, context: MessageContext) {
        if (location !is StaticLocation) {
            context.reply("I can't use live locations. Send a one-time location or a TZ identifier like Asia/Tokyo.")
            return
        }

        val zone = withContext(Dispatchers.IO) {
            timeZoneEngine.queryAll(location.latitude, location.longitude).distinct().singleOrNull()
        }
        if (zone == null) {
            context.reply("I couldn't determine your timezone. Send a TZ identifier like Asia/Tokyo.")
            return
        }
        saveTimezone(zone.id, context)
    }

    private suspend fun saveTimezone(timezone: String, context: MessageContext) {
        transaction(database) {
            UserTable.upsert(UserTable.telegramUserId) {
                it[UserTable.telegramUserId] = context.senderId
                it[UserTable.timezone] = timezone
            }
        }

        context.reply(
            "Timezone set to $timezone. Send another location or TZ identifier to update it, " +
                    "or /delete_me to remove your data."
        )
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

        when (result) {
            TranslateForMeRequestResult.SUCCESS -> context.reactOrReply(context.messageId, ACCEPT_REACTION, "Got it!")
            TranslateForMeRequestResult.ALREADY_LISTENING -> context.reply("Yep, you're already subscribed :)")
            TranslateForMeRequestResult.UNKNOWN_USER ->
                context.reply("First, send me your timezone in DM, then repeat the request :)")
        }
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

        when (result) {
            StopTranslatingForMeRequestResult.SUCCESS -> context.reactOrReply(context.messageId, ACCEPT_REACTION, "Done!")
            StopTranslatingForMeRequestResult.UNKNOWN_USER -> context.reply("I don't even know you :)")
            StopTranslatingForMeRequestResult.NOT_LISTENING -> context.reply("You aren't subscribed to anything :)")
        }
    }

    suspend fun setCalendar(context: MessageContext) {
        context.reply(CALENDAR_PROMPT, forceReply = true)
    }

    private suspend fun handleCalendarReply(text: String, context: MessageContext): Boolean {
        if (!context.isReplyToBotText(CALENDAR_PROMPT, INVALID_CALENDAR_PROMPT)) return false

        val id = text.trim()
        if (!calendarIdPattern.matches(id)) {
            context.reply(INVALID_CALENDAR_PROMPT, forceReply = true)
            return true
        }

        val result = registerCalendar(context.chatId, id)
        if (result == Registration.SUCCESS) {
            context.reactOrReply(
                context.messageId,
                ACCEPT_REACTION,
                "Done! Send `/unset_calendar` to disconnect.",
                parseMode = MarkdownParseMode,
            )
        } else {
            context.reply(result.message, button = CalendarRetryButton.RETRY)
        }
        return true
    }

    suspend fun retryCalendar(context: ScheduleContext, originalText: String?): String? {
        val id = originalText?.trim()?.takeIf(calendarIdPattern::matches) ?: return null
        val result = registerCalendar(context.chatId, id)
        context.editText(result.message, result.button)
        return result.button?.text ?: result.message
    }

    private enum class Registration(val message: String, val button: CalendarRetryButton? = null) {
        SUCCESS("Done!"),
        NO_ACCESS("$CALENDAR_ACCESS_HELP Then tap Retry.", CalendarRetryButton.NO_ACCESS),
        FAILED("I couldn't check the calendar just now. Tap Retry in a bit.", CalendarRetryButton.FAILED),
    }

    private suspend fun registerCalendar(chat: Long, id: String): Registration = calendarLock(chat).withLock {
        try {
            if (!calendar.canWrite(id)) return Registration.NO_ACCESS
        } catch (_: IOException) {
            return Registration.FAILED
        }
        transaction(database) {
            ChatCalendarTable.upsert(ChatCalendarTable.chatId) {
                it[chatId] = chat
                it[calendarId] = id
            }
        }
        return Registration.SUCCESS
    }

    suspend fun unsetCalendar(context: MessageContext) = calendarLock(context.chatId).withLock {
        transaction(database) {
            ChatCalendarTable.deleteWhere { chatId eq context.chatId }
        }
        context.reactOrReply(
            context.messageId,
            ACCEPT_REACTION,
            "Done! I won't add any more events to that calendar from this chat.",
        )
    }

    enum class ScheduleResult(val message: String, val isError: Boolean = true) {
        SUCCESS("Done! I added a one-hour event to your calendar :)", false),
        ASK_DATE("Tap again to confirm, or reply to my translation with another date :)", false),
        REPLY_DATE("Reply to my translation with just one date, like “tomorrow” or “Dec 25” :)"),
        UNSET("Send /set_calendar and reply to my prompt with the calendar ID. Then send me the time again :)"),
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
        calendarLock(context.chatId).withLock {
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
        return calendarLock(context.chatId).withLock {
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
            context.reactOrReply(context.messageId, ACCEPT_REACTION, "Got it! I'll use $date :)")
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
        if (handleCalendarReply(text, context) || text.isBlank() || handleDateReply(text, context)) return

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
            context.reply(rendered, quote = found.match.value, button = button)
        }
    }
}
