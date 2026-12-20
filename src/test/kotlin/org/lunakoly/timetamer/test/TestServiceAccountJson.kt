package org.lunakoly.timetamer.test

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.lunakoly.timetamer.env.Environment
import org.lunakoly.timetamer.env.decodeFromMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class TestServiceAccountJson {
    private val settings = mapOf(
        "BOT_TOKEN" to "test",
        "DB_URL" to "test",
        "DB_USER" to "test",
        "DB_PASSWORD" to "test",
    )

    @Test
    fun parsesObjectsAndEscapedNewlines() {
        val json = """{"private_key":"first\nsecond","metadata":{"id":42}}"""
        val environment = decodeFromMap<Environment>(settings + ("GOOGLE_SERVICE_ACCOUNT_JSON" to json))

        val expected = buildJsonObject {
            put("private_key", "first\nsecond")
            putJsonObject("metadata") { put("id", 42) }
        }
        assertEquals(expected, environment.GOOGLE_SERVICE_ACCOUNT_JSON)
    }

    @Test
    fun rejectsInvalidInputWithoutExposingCredentials() {
        for (invalid in listOf("""{"private_key":"secret" """, "[]", "null", "\"secret\"")) {
            assertFailsWith<SerializationException> {
                decodeFromMap<Environment>(settings + ("GOOGLE_SERVICE_ACCOUNT_JSON" to invalid))
            }
        }
    }

    @Test
    fun requiresServiceAccountJson() {
        val error = assertFailsWith<SerializationException> { decodeFromMap<Environment>(settings) }
        assertEquals("Missing value for GOOGLE_SERVICE_ACCOUNT_JSON", error.message)
    }
}
