package org.lunakoly.timetamer

import dev.inmo.tgbotapi.bot.TelegramBot
import dev.inmo.tgbotapi.extensions.api.answers.answerCallbackQuery
import dev.inmo.tgbotapi.extensions.api.edit.reply_markup.editMessageReplyMarkup
import dev.inmo.tgbotapi.extensions.api.telegramBot
import dev.inmo.tgbotapi.extensions.behaviour_builder.BehaviourContext
import dev.inmo.tgbotapi.extensions.behaviour_builder.buildBehaviourWithLongPolling
import dev.inmo.tgbotapi.extensions.behaviour_builder.triggers_handling.onCommand
import dev.inmo.tgbotapi.extensions.behaviour_builder.triggers_handling.onContentMessage
import dev.inmo.tgbotapi.extensions.behaviour_builder.triggers_handling.onMessageDataCallbackQuery
import dev.inmo.tgbotapi.extensions.utils.extensions.raw.text
import dev.inmo.tgbotapi.requests.send.SendTextMessage
import dev.inmo.tgbotapi.types.ReplyParameters
import dev.inmo.tgbotapi.types.buttons.InlineKeyboardButtons.CallbackDataInlineKeyboardButton
import dev.inmo.tgbotapi.types.buttons.InlineKeyboardMarkup
import dev.inmo.tgbotapi.types.chat.PrivateChat
import dev.inmo.tgbotapi.types.message.MarkdownParseMode
import dev.inmo.tgbotapi.types.message.abstracts.AccessibleMessage
import dev.inmo.tgbotapi.types.message.abstracts.PossiblyMarkedUp
import dev.inmo.tgbotapi.utils.RiskFeature
import org.jetbrains.exposed.v1.jdbc.Database
import org.lunakoly.timetamer.api.BotApi
import org.lunakoly.timetamer.api.ScheduleButton
import org.lunakoly.timetamer.bot.createContextFor
import org.lunakoly.timetamer.calendar.GoogleCalendar
import org.lunakoly.timetamer.env.parseEnvironment
import org.lunakoly.timetamer.util.isCommand

private fun CallbackDataInlineKeyboardButton.asMarkup() = InlineKeyboardMarkup(listOf(listOf(this)))

context(bot: TelegramBot)
suspend fun quote(message: AccessibleMessage, text: String, quote: String, button: ScheduleButton?) {
    val request = SendTextMessage(
        chatId = message.chat.id,
        text = text,
        replyMarkup = button?.let {
            CallbackDataInlineKeyboardButton("Schedule in Google Calendar", it.callbackData).asMarkup()
        },
        replyParameters = ReplyParameters(
            chatIdentifier = message.chat.id,
            messageId = message.messageId,
            quote = quote,
            quoteParseMode = MarkdownParseMode,
        )
    )

    bot.execute(request)
}

fun BehaviourContext.configurePrivateChats(botApi: BotApi) {
    onCommand("start", initialFilter = { it.chat is PrivateChat }) {
        botApi.start(createContextFor(it) ?: return@onCommand)
    }

    onCommand("delete_me", initialFilter = { it.chat is PrivateChat }) {
        botApi.deleteMe(createContextFor(it) ?: return@onCommand)
    }

    @OptIn(RiskFeature::class)
    onContentMessage(initialFilter = { it.chat is PrivateChat && it.text?.isCommand != true }) { message ->
        @OptIn(RiskFeature::class)
        val text = message.text ?: return@onContentMessage
        botApi.onPrivateChatMessage(text, createContextFor(message) ?: return@onContentMessage)
    }
}

fun BehaviourContext.configurePublicChats(botApi: BotApi) {
    configureCalendar(botApi)

    onCommand("translate_time_for_me", initialFilter = { it.chat !is PrivateChat }) { message ->
        botApi.translateTimeForMe(createContextFor(message) ?: return@onCommand)
    }

    onCommand("stop_translating_time_for_me", initialFilter = { it.chat !is PrivateChat }) { message ->
        botApi.stopTranslatingTimeForMe(createContextFor(message) ?: return@onCommand)
    }

    @OptIn(RiskFeature::class)
    onContentMessage(initialFilter = { it.chat !is PrivateChat && it.text?.isCommand != true }) { message ->
        @OptIn(RiskFeature::class)
        val text = message.text ?: return@onContentMessage
        botApi.onGroupChatMessage(text, createContextFor(message) ?: return@onContentMessage)
    }
}

fun BehaviourContext.configureCalendar(botApi: BotApi) {
    onCommand(
        "set_calendar",
        requireOnlyCommandInMessage = false,
        initialFilter = { it.chat !is PrivateChat && it.content.text.startsWith("/set_calendar") },
    ) { message ->
        val calendarId = message.content.text.dropWhile { !it.isWhitespace() }.trim()
        botApi.setCalendar(calendarId, createContextFor(message) ?: return@onCommand)
    }

    onCommand("unset_calendar", initialFilter = { it.chat !is PrivateChat }) { message ->
        botApi.unsetCalendar(createContextFor(message) ?: return@onCommand)
    }

    onMessageDataCallbackQuery(
        initialFilter = { it.message.chat !is PrivateChat && it.data.startsWith("schedule:") },
    ) { query ->
        // Clients can send arbitrary callback data. Only accept the button on this message.
        val keyboard = (query.message as? PossiblyMarkedUp)?.replyMarkup?.keyboard
        val matchesMessage = keyboard.orEmpty().flatten().any {
            it is CallbackDataInlineKeyboardButton && it.callbackData == query.data
        }
        val button = ScheduleButton.parse(query.data)
        if (!matchesMessage || button == null) {
            answerCallbackQuery(query, "Oops, this button doesn't work anymore. Send me the time again :)")
            return@onMessageDataCallbackQuery
        }

        val result = botApi.schedule(query.message.chat.id.chatId.long, button)
        val scheduled = result == BotApi.ScheduleResult.SUCCESS
        answerCallbackQuery(query, result.message, showAlert = !scheduled)
        if (scheduled) editMessageReplyMarkup(query.message)
    }
}

suspend fun main() {
    val environment = parseEnvironment()
    val calendar = GoogleCalendar.fromJson(environment.GOOGLE_SERVICE_ACCOUNT_JSON)
    val bot = telegramBot(environment.BOT_TOKEN)

    val db = Database.connect(
        url = environment.DB_URL,
        user = environment.DB_USER,
        password = environment.DB_PASSWORD,
    )
    val botApi = BotApi(db, calendar)

    bot.buildBehaviourWithLongPolling {
        configurePrivateChats(botApi)
        configurePublicChats(botApi)
    }.join()
}
