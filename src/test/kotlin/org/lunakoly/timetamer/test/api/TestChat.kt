package org.lunakoly.timetamer.test.api

import org.lunakoly.timetamer.api.ScheduleButton

class TestChat(val chatId: Long, vararg members: Long) {
    val members = members.toMutableList()
    val messages = mutableListOf<MessageRecord>()

    data class MessageRecord(val text: String, val quote: String?, val scheduleButton: ScheduleButton?)
}

fun TestChat.addUser(userId: Long): TestMessageContext =
    TestMessageContext(userId, this).also { members += userId }
