package org.lunakoly.timetamer.bot

import dev.inmo.tgbotapi.bot.exceptions.MessageIsNotModifiedException
import dev.inmo.tgbotapi.bot.exceptions.RequestException
import dev.inmo.tgbotapi.extensions.api.edit.reply_markup.editMessageReplyMarkup
import dev.inmo.tgbotapi.extensions.api.edit.text.editMessageText
import dev.inmo.tgbotapi.extensions.api.send.setMessageReaction
import dev.inmo.tgbotapi.extensions.behaviour_builder.BehaviourContext
import dev.inmo.tgbotapi.requests.send.SendTextMessage
import dev.inmo.tgbotapi.types.MessageId
import dev.inmo.tgbotapi.types.ReplyParameters
import dev.inmo.tgbotapi.types.buttons.InlineKeyboardButtons.CallbackDataInlineKeyboardButton
import dev.inmo.tgbotapi.types.buttons.InlineKeyboardMarkup
import dev.inmo.tgbotapi.types.message.ParseMode
import dev.inmo.tgbotapi.types.message.abstracts.AccessibleMessage
import org.lunakoly.timetamer.api.BotButton
import org.lunakoly.timetamer.api.ScheduleContext
import java.io.IOException

fun BotButton.markup() = InlineKeyboardMarkup(
    listOf(listOf(CallbackDataInlineKeyboardButton(text, callbackData)))
)

open class TelegramScheduleContext(
    val telegramBot: BehaviourContext,
    message: AccessibleMessage,
) : ScheduleContext {
    val chat = message.chat.id
    override val chatId = chat.chatId.long
    override val messageId = message.messageId.long

    override suspend fun editButton(messageId: Long, button: BotButton?) = edit {
        telegramBot.editMessageReplyMarkup(chat, MessageId(messageId), replyMarkup = button?.markup())
    }

    override suspend fun editText(text: String, button: BotButton?) = edit {
        telegramBot.editMessageText(chat, MessageId(messageId), text, replyMarkup = button?.markup())
    }

    private inline fun edit(action: () -> Unit) {
        try {
            action()
        } catch (_: MessageIsNotModifiedException) {
            // Telegram already shows the requested state.
        }
    }

    override suspend fun tryReact(messageId: Long, emoji: String): Boolean = try {
        telegramBot.setMessageReaction(chat, MessageId(messageId), emoji)
        true
    } catch (_: IOException) {
        false
    }

    override suspend fun sendReactionFallback(messageId: Long, text: String, parseMode: ParseMode?) {
        val request = SendTextMessage(
            chatId = chat,
            text = text,
            parseMode = parseMode,
            replyParameters = ReplyParameters(chat, MessageId(messageId), allowSendingWithoutReply = true),
        )
        try {
            telegramBot.execute(request)
        } catch (error: RequestException) {
            // A rejected confirmation shouldn't stop the calendar request.
            System.getLogger(javaClass.name).log(
                System.Logger.Level.WARNING,
                "Telegram rejected the reaction and its text fallback (${error.javaClass.simpleName})",
            )
        }
    }
}
