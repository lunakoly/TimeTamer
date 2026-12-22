package org.lunakoly.timetamer

import dev.inmo.tgbotapi.bot.TelegramBot
import dev.inmo.tgbotapi.extensions.api.answers.answerCallbackQuery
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
import dev.inmo.tgbotapi.types.chat.PrivateChat
import dev.inmo.tgbotapi.types.message.MarkdownParseMode
import dev.inmo.tgbotapi.types.message.abstracts.AccessibleMessage
import dev.inmo.tgbotapi.types.message.abstracts.PossiblyMarkedUp
import dev.inmo.tgbotapi.types.message.abstracts.PossiblyReplyMessage
import dev.inmo.tgbotapi.types.message.content.LocationContent
import dev.inmo.tgbotapi.utils.RiskFeature
import org.jetbrains.exposed.v1.jdbc.Database
import org.lunakoly.timetamer.api.BotApi
import org.lunakoly.timetamer.api.BotButton
import org.lunakoly.timetamer.api.CalendarRetryButton
import org.lunakoly.timetamer.api.ScheduleButton
import org.lunakoly.timetamer.bot.TelegramScheduleContext
import org.lunakoly.timetamer.bot.createContextFor
import org.lunakoly.timetamer.bot.markup
import org.lunakoly.timetamer.calendar.GoogleCalendar
import org.lunakoly.timetamer.env.parseEnvironment
import org.lunakoly.timetamer.util.isCommand

context(bot: TelegramBot)
suspend fun quote(message: AccessibleMessage, text: String, quote: String, button: BotButton?) {
    val request = SendTextMessage(
        chatId = message.chat.id,
        text = text,
        replyMarkup = button?.markup(),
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
        val context = createContextFor(message) ?: return@onContentMessage
        when (val content = message.content) {
            is LocationContent -> botApi.onPrivateChatLocation(content.location, context)
            else -> message.text?.let { botApi.onPrivateChatMessage(it, context) }
        }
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
        val text = message.text ?: if (message.replyTo != null) "" else return@onContentMessage
        botApi.onGroupChatMessage(text, createContextFor(message) ?: return@onContentMessage)
    }
}

fun BehaviourContext.configureCalendar(botApi: BotApi) {
    onCommand("set_calendar", initialFilter = { it.chat !is PrivateChat }) { message ->
        botApi.setCalendar(createContextFor(message) ?: return@onCommand)
    }

    onCommand("unset_calendar", initialFilter = { it.chat !is PrivateChat }) { message ->
        botApi.unsetCalendar(createContextFor(message) ?: return@onCommand)
    }

    onMessageDataCallbackQuery(
        initialFilter = {
            it.message.chat !is PrivateChat &&
                    (it.data == CalendarRetryButton.DATA || it.data.startsWith("schedule:") || it.data.startsWith("s:"))
        },
    ) { query ->
        // Clients can send arbitrary callback data. Only accept the button on this message.
        val keyboard = (query.message as? PossiblyMarkedUp)?.replyMarkup?.keyboard
        val matchesMessage = keyboard.orEmpty().flatten().any {
            it is CallbackDataInlineKeyboardButton && it.callbackData == query.data
        }
        val context = TelegramScheduleContext(this, query.message)
        if (query.data == CalendarRetryButton.DATA) {
            // The retry message is a direct reply to the submitted calendar ID.
            val original = (query.message as? PossiblyReplyMessage)?.replyTo
            @OptIn(RiskFeature::class)
            val answer = if (matchesMessage && original?.chat?.id == context.chat) {
                botApi.retryCalendar(context, original.text)
            } else null
            answerCallbackQuery(query, answer ?: "This retry has expired. Send /set_calendar again.")
            return@onMessageDataCallbackQuery
        }

        val button = ScheduleButton.parse(query.data)
        if (!matchesMessage || button == null) {
            answerCallbackQuery(query, "Oops, this button doesn't work anymore. Send me the time again :)")
            return@onMessageDataCallbackQuery
        }

        val result = botApi.schedule(context, button)
        answerCallbackQuery(query, result.message, showAlert = result.isError)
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
