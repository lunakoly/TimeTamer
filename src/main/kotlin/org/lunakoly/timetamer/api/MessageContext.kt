package org.lunakoly.timetamer.api

import dev.inmo.tgbotapi.types.message.ParseMode

interface BotButton {
    val text: String
    val callbackData: String
}

enum class CalendarRetryButton(override val text: String) : BotButton {
    RETRY("Retry"),
    NO_ACCESS("Still no access. Tap to retry"),
    FAILED("Check failed. Tap to retry");

    override val callbackData get() = DATA

    companion object {
        const val DATA = "retry_calendar"
    }
}

interface ScheduleContext {
    val chatId: Long
    val messageId: Long

    suspend fun editButton(messageId: Long, button: BotButton?)
    suspend fun editText(text: String, button: BotButton?)
    suspend fun tryReact(messageId: Long, emoji: String): Boolean
    suspend fun sendReactionFallback(messageId: Long, text: String, parseMode: ParseMode?)

    suspend fun reactOrReply(messageId: Long, emoji: String, confirmation: String, parseMode: ParseMode? = null) {
        if (!tryReact(messageId, emoji)) sendReactionFallback(messageId, "$emoji $confirmation", parseMode)
    }
}

interface MessageContext : ScheduleContext {
    val senderId: Long
    val authorId: Long
    val replyToId: Long?
    suspend fun isReplyToBotText(vararg texts: String): Boolean
    suspend fun repliedButton(): ScheduleButton?

    suspend fun reply(
        text: String,
        parseMode: ParseMode? = null,
        quote: String? = null,
        button: BotButton? = null,
        forceReply: Boolean = false,
    )

    suspend fun isChatMember(userId: Long): Boolean
}
