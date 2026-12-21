package org.lunakoly.timetamer.api

import dev.inmo.tgbotapi.types.message.ParseMode

interface ScheduleContext {
    val chatId: Long
    val messageId: Long

    suspend fun editButton(messageId: Long, button: ScheduleButton?)
    suspend fun tryReact(messageId: Long, emoji: String): Boolean
    suspend fun sendReactionFallback(messageId: Long, text: String)

    suspend fun reactOrReply(messageId: Long, emoji: String, confirmation: String) {
        if (!tryReact(messageId, emoji)) sendReactionFallback(messageId, "$emoji $confirmation")
    }
}

interface MessageContext : ScheduleContext {
    val senderId: Long
    val authorId: Long
    val replyToId: Long?
    suspend fun repliedButton(): ScheduleButton?

    suspend fun reply(
        text: String,
        parseMode: ParseMode? = null,
        quote: String? = null,
        scheduleButton: ScheduleButton? = null,
    )

    suspend fun isChatMember(userId: Long): Boolean
}
