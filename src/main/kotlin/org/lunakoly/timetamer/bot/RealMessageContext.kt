package org.lunakoly.timetamer.bot

import dev.inmo.tgbotapi.extensions.api.bot.getMe
import dev.inmo.tgbotapi.extensions.api.chat.members.getChatMember
import dev.inmo.tgbotapi.extensions.api.send.reply
import dev.inmo.tgbotapi.extensions.behaviour_builder.BehaviourContext
import dev.inmo.tgbotapi.extensions.behaviour_builder.utils.botInfo
import dev.inmo.tgbotapi.extensions.utils.extensions.isLeftOrKicked
import dev.inmo.tgbotapi.extensions.utils.extensions.raw.forward_from
import dev.inmo.tgbotapi.extensions.utils.extensions.raw.from
import dev.inmo.tgbotapi.types.ChatId
import dev.inmo.tgbotapi.types.RawChatId
import dev.inmo.tgbotapi.types.buttons.InlineKeyboardButtons.CallbackDataInlineKeyboardButton
import dev.inmo.tgbotapi.types.buttons.ReplyForce
import dev.inmo.tgbotapi.types.chat.User
import dev.inmo.tgbotapi.types.message.ParseMode
import dev.inmo.tgbotapi.types.message.abstracts.CommonMessage
import dev.inmo.tgbotapi.types.message.content.TextContent
import dev.inmo.tgbotapi.utils.RiskFeature
import org.lunakoly.timetamer.api.BotButton
import org.lunakoly.timetamer.api.CALENDAR_ID_EXAMPLE
import org.lunakoly.timetamer.api.MessageContext
import org.lunakoly.timetamer.api.ScheduleButton
import org.lunakoly.timetamer.quote

class RealMessageContext(
    val message: CommonMessage<*>,
    val sender: User,
    val author: User,
    telegramBot: BehaviourContext,
) : TelegramScheduleContext(telegramBot, message), MessageContext {
    override val senderId: Long get() = sender.id.chatId.long
    override val authorId: Long get() = author.id.chatId.long
    override val replyToId: Long? get() = message.replyTo?.messageId?.long

    private suspend fun isOwnMessage(original: CommonMessage<*>): Boolean {
        val me = telegramBot.botInfo() ?: telegramBot.getMe()
        @OptIn(RiskFeature::class)
        return original.from?.id == me.id && original.chat.id == chat
    }

    override suspend fun isReplyToBotText(vararg texts: String): Boolean {
        val original = message.replyTo as? CommonMessage<*> ?: return false
        val text = (original.content as? TextContent)?.text ?: return false
        return text in texts && isOwnMessage(original)
    }

    override suspend fun repliedButton(): ScheduleButton? {
        val original = message.replyTo as? CommonMessage<*> ?: return null
        val button = original.replyMarkup?.keyboard?.singleOrNull()?.singleOrNull()
            as? CallbackDataInlineKeyboardButton ?: return null
        val parsed = ScheduleButton.parse(button.callbackData) ?: return null
        return parsed.takeIf { isOwnMessage(original) }
    }

    override suspend fun reply(
        text: String,
        parseMode: ParseMode?,
        quote: String?,
        button: BotButton?,
        forceReply: Boolean,
    ) {
        with(telegramBot) {
            if (quote != null) return@with quote(message, text, quote, button)
            val markup = if (forceReply) ReplyForce.Selective(CALENDAR_ID_EXAMPLE) else button?.markup()
            reply(message, text, parseMode = parseMode, replyMarkup = markup)
        }
    }

    override suspend fun isChatMember(userId: Long): Boolean {
        val wrappedUserId = ChatId(RawChatId(userId))
        return !telegramBot.getChatMember(chat, wrappedUserId).isLeftOrKicked
    }
}

fun BehaviourContext.createContextFor(message: CommonMessage<*>): RealMessageContext? {
    @OptIn(RiskFeature::class)
    val sender = message.from ?: return null

    @OptIn(RiskFeature::class)
    return RealMessageContext(
        message = message,
        sender = sender,
        author = message.forward_from ?: sender,
        telegramBot = this,
    )
}
