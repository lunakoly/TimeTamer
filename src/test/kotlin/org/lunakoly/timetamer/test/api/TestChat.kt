package org.lunakoly.timetamer.test.api

import dev.inmo.tgbotapi.types.message.ParseMode
import org.lunakoly.timetamer.api.BotButton
import org.lunakoly.timetamer.api.ScheduleButton

class TestChat(val chatId: Long, vararg members: Long) {
    val members = members.toMutableList()
    val messages = mutableListOf<MessageRecord>()
    val reactions = mutableMapOf<Long, String>()
    var allowReactions = true

    data class MessageRecord(
        val text: String,
        val quote: String?,
        val button: BotButton?,
        val replyTo: Long = 0,
        val forceReply: Boolean = false,
        val parseMode: ParseMode? = null,
    ) {
        val scheduleButton get() = button as? ScheduleButton
    }
}

fun TestChat.addUser(userId: Long): TestMessageContext =
    TestMessageContext(userId, this).also { members += userId }
