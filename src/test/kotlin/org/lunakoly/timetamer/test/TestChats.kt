package org.lunakoly.timetamer.test

import dev.inmo.tgbotapi.types.location.LiveLocation
import dev.inmo.tgbotapi.types.location.StaticLocation
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.lunakoly.timetamer.api.ACCEPT_REACTION
import org.lunakoly.timetamer.api.BotApi
import org.lunakoly.timetamer.db.userExists
import org.lunakoly.timetamer.db.userTimezone
import org.lunakoly.timetamer.test.api.TestCalendarClient
import org.lunakoly.timetamer.test.api.TestChat
import org.lunakoly.timetamer.test.api.TestMessageContext
import org.lunakoly.timetamer.test.api.addUser
import org.lunakoly.timetamer.test.api.asForwardedFrom
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

class TestChats {
    private val clock = object : Clock {
        override fun now() = Instant.parse("2026-07-01T04:00:00Z")
    }

    private fun prepareTempDb(): Database {
        val tempDir = createTempDirectory().toFile()
        val tempDbFile = tempDir.resolve("temp-time-tamer.db")

        return Database.connect(
            url = "jdbc:sqlite:${tempDbFile.absolutePath}",
            user = "dummy",
            password = "none",
        )
    }

    private inline fun testBot(crossinline block: suspend (BotApi) -> Unit) {
        val bot = BotApi(prepareTempDb(), TestCalendarClient().calendar, clock)
        runBlocking { block(bot) }
    }

    private inline fun testSingleUser(crossinline block: suspend (BotApi, TestMessageContext) -> Unit) {
        val privateChat = TestChat(100L)
        val user = privateChat.addUser(1L)

        testBot { bot -> block(bot, user) }
    }

    @Test
    fun testDeleteMe() = testSingleUser { bot, user ->
        bot.start(user)
        bot.onPrivateChatMessage("Europe/Nicosia", user)

        transaction(bot.database) {
            assertTrue(userExists(user.senderId))
        }

        bot.deleteMe(user)

        transaction(bot.database) {
            assertFalse(userExists(user.senderId))
        }
    }

    @Test
    fun testTimeZoneSetting() = testSingleUser { bot, user ->
        bot.onPrivateChatMessage("Ha-ha", user)

        transaction(bot.database) {
            assertFalse(userExists(user.senderId))
        }

        bot.onPrivateChatMessage("Europe/Nicosia", user)

        transaction(bot.database) {
            val timeZone = userTimezone(user.senderId)
            assertEquals("Europe/Nicosia", timeZone)
        }

        bot.onPrivateChatMessage("Ha-ha", user)

        transaction(bot.database) {
            val timeZone = userTimezone(user.senderId)
            assertEquals("Europe/Nicosia", timeZone)
        }

        bot.onPrivateChatMessage("Asia/Tokyo", user)

        transaction(bot.database) {
            val timeZone = userTimezone(user.senderId)
            assertEquals("Asia/Tokyo", timeZone)
        }
    }

    @Test
    fun oneTimeLocationAndTimezoneIdAreInterchangeable() = testSingleUser { bot, user ->
        bot.onPrivateChatLocation(StaticLocation(latitude = 35.6762, longitude = 139.6503), user)
        assertEquals("Asia/Tokyo", transaction(bot.database) { userTimezone(user.senderId) })
        assertTrue(user.chat.messages.last().text.contains("Asia/Tokyo"))

        bot.onPrivateChatMessage("Europe/Nicosia", user)
        assertEquals("Europe/Nicosia", transaction(bot.database) { userTimezone(user.senderId) })

        bot.onPrivateChatLocation(StaticLocation(latitude = 40.7128, longitude = -74.0060), user)
        assertEquals("America/New_York", transaction(bot.database) { userTimezone(user.senderId) })
    }

    @Test
    fun liveAndUnresolvedLocationsLeaveTimezoneUnchanged() = testSingleUser { bot, user ->
        bot.onPrivateChatMessage("UTC", user)

        bot.onPrivateChatLocation(LiveLocation(latitude = 35.6762, longitude = 139.6503), user)
        assertTrue(user.chat.messages.last().text.contains("one-time location"))
        assertEquals("UTC", transaction(bot.database) { userTimezone(user.senderId) })

        bot.onPrivateChatLocation(StaticLocation(latitude = 91.0, longitude = 0.0), user)
        assertTrue(user.chat.messages.last().text.contains("TZ identifier"))
        assertEquals("UTC", transaction(bot.database) { userTimezone(user.senderId) })
    }

    @Test
    fun testSubscription() {
        val groupChat = TestChat(100L)
        val user1GroupContext = groupChat.addUser(1L)
        val user2GroupContext = groupChat.addUser(2L)
        val user1PrivateContext = TestChat(101L).addUser(user1GroupContext.senderId)
        val user2PrivateContext = TestChat(102L).addUser(user2GroupContext.senderId)

        testBot { bot ->
            bot.onPrivateChatMessage("Europe/Nicosia", user1PrivateContext)
            bot.onPrivateChatMessage("Asia/Tokyo", user2PrivateContext)

            bot.onGroupChatMessage("at 4", user1GroupContext)
            assertEquals("at 4", groupChat.messages.last().quote)
            assertEquals("Europe/Nicosia: 4:00 pm", groupChat.messages.last().text)

            bot.translateTimeForMe(user2GroupContext.copy(messageId = 41))
            assertEquals(ACCEPT_REACTION, groupChat.reactions[41L])
            assertEquals(1, groupChat.messages.size)

            bot.onGroupChatMessage("at 10:32 am", user1GroupContext)
            assertEquals("at 10:32 am", groupChat.messages.last().quote)
            assertEquals("Asia/Tokyo: 4:32 pm\nEurope/Nicosia: 10:32 am", groupChat.messages.last().text)

            val messageCount = groupChat.messages.size
            bot.stopTranslatingTimeForMe(user2GroupContext.copy(messageId = 42))
            assertEquals(ACCEPT_REACTION, groupChat.reactions[42L])
            assertEquals(messageCount, groupChat.messages.size)

            bot.onGroupChatMessage("at 3:00", user1GroupContext)
            assertEquals("at 3:00", groupChat.messages.last().quote)
            assertEquals("Europe/Nicosia: 3:00 pm", groupChat.messages.last().text)

            bot.translateTimeForMe(user1GroupContext)
            bot.translateTimeForMe(user2GroupContext)

            bot.onGroupChatMessage("at 1:00", user1GroupContext)
            assertEquals("at 1:00", groupChat.messages.last().quote)
            assertEquals("Europe/Nicosia: 1:00 pm\nAsia/Tokyo: 7:00 pm", groupChat.messages.last().text)

            bot.onGroupChatMessage("at 1:00", user2GroupContext)
            assertEquals("at 1:00", groupChat.messages.last().quote)
            assertEquals("Europe/Nicosia: 7:00 am\nAsia/Tokyo: 1:00 pm", groupChat.messages.last().text)
        }
    }

    @Test
    fun subscriptionChangesFallBackToRepliesWhenReactionsAreDisabled() = testSingleUser { bot, user ->
        bot.onPrivateChatMessage("UTC", user)
        val chat = TestChat(-100L)
        val member = chat.addUser(user.senderId)
        chat.allowReactions = false

        bot.translateTimeForMe(member.copy(messageId = 41))
        assertTrue(chat.reactions.isEmpty())
        assertEquals(41L, chat.messages.single().replyTo)
        assertEquals("$ACCEPT_REACTION Got it!", chat.messages.single().text)

        bot.stopTranslatingTimeForMe(member.copy(messageId = 42))
        assertTrue(chat.reactions.isEmpty())
        assertEquals(42L, chat.messages.last().replyTo)
        assertEquals("$ACCEPT_REACTION Done!", chat.messages.last().text)

        chat.allowReactions = true
        bot.stopTranslatingTimeForMe(member.copy(messageId = 43))
        assertTrue(chat.reactions.isEmpty())
        assertEquals("You aren't subscribed to anything :)", chat.messages.last().text)
    }

    @Test
    fun duplicateSubscriptionExplainsWhyNothingChanged() = testSingleUser { bot, user ->
        bot.onPrivateChatMessage("UTC", user)
        val chat = TestChat(-100L)
        val member = chat.addUser(user.senderId)
        bot.translateTimeForMe(member.copy(messageId = 41))
        bot.translateTimeForMe(member.copy(messageId = 42))

        assertEquals(mapOf(41L to ACCEPT_REACTION), chat.reactions)
        assertEquals("Yep, you're already subscribed :)", chat.messages.single().text)
    }

    @Test
    fun datedTranslationsUseLocalCalendarDaysAndSeasonalOffsets() {
        val chat = TestChat(100L)
        val author = chat.addUser(1L)
        val reader = chat.addUser(2L)
        testBot { bot ->
            bot.onPrivateChatMessage("Europe/Nicosia", author)
            bot.onPrivateChatMessage("Asia/Tokyo", reader)
            bot.translateTimeForMe(reader)

            bot.onGroupChatMessage("Meet at 8 pm on Dec 10?", author)
            val reply = chat.messages.last()
            assertEquals("at 8 pm on Dec 10", reply.quote)
            assertEquals("Asia/Tokyo: 3:00 am (Dec 11)\nEurope/Nicosia: 8:00 pm (Dec 10)", reply.text)
        }
    }

    @Test
    fun testOperationsOnMissingUser() = testSingleUser { bot, user ->
        val groupChat = TestChat(100L)
        val userPrivate = groupChat.addUser(user.senderId)

        bot.deleteMe(userPrivate)

        bot.translateTimeForMe(user)
        assertEquals("First, send me your timezone in DM, then repeat the request :)", user.chat.messages.last().text)
        bot.stopTranslatingTimeForMe(user)
        assertTrue(user.chat.reactions.isEmpty())
        assertEquals("I don't even know you :)", user.chat.messages.last().text)
    }

    @Test
    fun testForwarding() {
        val groupChat = TestChat(100L)
        val user1GroupContext = groupChat.addUser(1L)
        val user2GroupContext = groupChat.addUser(2L)
        val user1PrivateContext = TestChat(101L).addUser(user1GroupContext.senderId)
        val user2PrivateContext = TestChat(102L).addUser(user2GroupContext.senderId)

        testBot { bot ->
            bot.onPrivateChatMessage("Europe/Nicosia", user1PrivateContext)
            bot.onPrivateChatMessage("Asia/Tokyo", user2PrivateContext)

            bot.translateTimeForMe(user1GroupContext)
            bot.translateTimeForMe(user2GroupContext)

            bot.onGroupChatMessage("at 4", user1GroupContext)
            assertEquals("at 4", groupChat.messages.last().quote)
            assertEquals("Europe/Nicosia: 4:00 pm\nAsia/Tokyo: 10:00 pm", groupChat.messages.last().text)

            bot.onGroupChatMessage("at 4", user2GroupContext)
            assertEquals("at 4", groupChat.messages.last().quote)
            assertEquals("Europe/Nicosia: 10:00 am\nAsia/Tokyo: 4:00 pm", groupChat.messages.last().text)

            bot.onGroupChatMessage("at 4", user2GroupContext.asForwardedFrom(user1GroupContext.senderId))
            assertEquals("at 4", groupChat.messages.last().quote)
            assertEquals("Europe/Nicosia: 4:00 pm\nAsia/Tokyo: 10:00 pm", groupChat.messages.last().text)
        }
    }
}
