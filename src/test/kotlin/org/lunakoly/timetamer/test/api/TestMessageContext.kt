package org.lunakoly.timetamer.test.api

import dev.inmo.tgbotapi.types.message.ParseMode
import org.lunakoly.timetamer.api.BotButton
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

    override suspend fun isReplyToBotText(vararg texts: String): Boolean {
        val id = replyToId ?: return false
        val original = chat.messages.getOrNull(id.toInt() - 1) ?: return false
        return original.text in texts
    }

    override suspend fun repliedButton(): ScheduleButton? {
        val id = replyToId ?: return null
        val button = chat.messages.getOrNull(id.toInt() - 1)?.scheduleButton ?: return null
        return ScheduleButton.parse(button.callbackData)
    }

    override suspend fun reply(
        text: String,
        parseMode: ParseMode?,
        quote: String?,
        button: BotButton?,
        forceReply: Boolean,
    ) {
        chat.messages += TestChat.MessageRecord(text, quote, button, messageId, forceReply, parseMode)
    }

    override suspend fun sendReactionFallback(messageId: Long, text: String, parseMode: ParseMode?) {
        chat.messages += TestChat.MessageRecord(text, null, null, messageId, parseMode = parseMode)
    }

    override suspend fun editButton(messageId: Long, button: BotButton?) {
        val index = messageId.toInt() - 1
        chat.messages[index] = chat.messages[index].copy(button = button)
    }

    override suspend fun editText(text: String, button: BotButton?) {
        val index = messageId.toInt() - 1
        chat.messages[index] = chat.messages[index].copy(text = text, button = button)
    }

    override suspend fun tryReact(messageId: Long, emoji: String): Boolean {
        if (!chat.allowReactions) return false
        chat.reactions[messageId] = emoji
        return true
    }

    override suspend fun isChatMember(userId: Long): Boolean = userId in chat.members
}

fun TestMessageContext.asForwardedFrom(authorId: Long) = copy(authorId = authorId)
