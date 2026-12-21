package org.lunakoly.timetamer.test.api

import dev.inmo.tgbotapi.types.message.ParseMode
import org.lunakoly.timetamer.api.MessageContext
import org.lunakoly.timetamer.api.ScheduleButton

data class TestMessageContext(
    override val senderId: Long,
    val chat: TestChat,
    override val authorId: Long = senderId,
    override val messageId: Long = 0,
    override val replyToId: Long? = null,
) : MessageContext {
    override val chatId: Long get() = chat.chatId

    override suspend fun repliedButton(): ScheduleButton? {
        val id = replyToId ?: return null
        val button = chat.messages.getOrNull(id.toInt() - 1)?.scheduleButton ?: return null
        return ScheduleButton.parse(button.callbackData)
    }

    override suspend fun reply(text: String, parseMode: ParseMode?, quote: String?, scheduleButton: ScheduleButton?) {
        chat.messages += TestChat.MessageRecord(text, quote, scheduleButton, messageId)
    }

    override suspend fun sendReactionFallback(messageId: Long, text: String) {
        chat.messages += TestChat.MessageRecord(text, null, null, messageId)
    }

    override suspend fun editButton(messageId: Long, button: ScheduleButton?) {
        val index = messageId.toInt() - 1
        chat.messages[index] = chat.messages[index].copy(scheduleButton = button)
    }

    override suspend fun tryReact(messageId: Long, emoji: String): Boolean {
        if (!chat.allowReactions) return false
        chat.reactions[messageId] = emoji
        return true
    }

    override suspend fun isChatMember(userId: Long): Boolean = userId in chat.members
}

fun TestMessageContext.asForwardedFrom(authorId: Long) = copy(authorId = authorId)
