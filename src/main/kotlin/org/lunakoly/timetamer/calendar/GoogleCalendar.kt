package org.lunakoly.timetamer.calendar

import com.google.api.client.http.HttpResponseException
import com.google.api.client.http.javanet.NetHttpTransport
import com.google.api.client.json.gson.GsonFactory
import com.google.api.client.util.DateTime
import com.google.api.services.calendar.Calendar
import com.google.api.services.calendar.CalendarScopes
import com.google.api.services.calendar.model.Event
import com.google.api.services.calendar.model.EventDateTime
import com.google.auth.http.HttpCredentialsAdapter
import com.google.auth.oauth2.ServiceAccountCredentials
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

const val SCHEDULER_EMAIL = "scheduler@time-tamer-bot.iam.gserviceaccount.com"
internal const val ACCESS_ROLE_FIELD = "accessRole"

class GoogleCalendar(private val client: Calendar) {
    companion object {
        fun fromJson(json: JsonObject): GoogleCalendar {
            val account = Json.encodeToString(json).byteInputStream().use { ServiceAccountCredentials.fromStream(it) }
            require(account.clientEmail == SCHEDULER_EMAIL) { "Expected credentials for $SCHEDULER_EMAIL" }
            val auth = HttpCredentialsAdapter(account.createScoped(listOf(CalendarScopes.CALENDAR_EVENTS)))
            val client = Calendar.Builder(NetHttpTransport(), GsonFactory.getDefaultInstance()) { request ->
                auth.initialize(request)
                request.connectTimeout = 3000
                request.readTimeout = 5000
            }.setApplicationName("Time Tamer").build()
            return GoogleCalendar(client)
        }
    }

    suspend fun canWrite(calendarId: String): Boolean = withContext(Dispatchers.IO) {
        // A shared calendar need not be subscribed to in the service account's calendar list.
        try {
            val events = client.events().list(calendarId)
                .setMaxResults(1)
                .setFields(ACCESS_ROLE_FIELD)
                .execute()
            events.accessRole in setOf("writer", "writerWithoutPrivateAccess", "owner")
        } catch (e: HttpResponseException) {
            if (e.statusCode == 403 || e.statusCode == 404) false else throw e
        }
    }

    suspend fun trySchedule(calendarId: String, eventId: String, start: Instant): Boolean = withContext(Dispatchers.IO) {
        val event = Event()
            .setId(eventId)
            .setSummary("Event")
            .setDescription("Scheduled by Time Tamer.")
            .setStart(start.asEventTime())
            .setEnd((start + 1.hours).asEventTime())
        try {
            client.events().insert(calendarId, event).setFields("id").execute()
        } catch (e: HttpResponseException) {
            // Repeated clicks and retries use the same Google event ID.
            when (e.statusCode) {
                403, 404 -> return@withContext false
                409 -> return@withContext true
                else -> throw e
            }
        }
        true
    }

    private fun Instant.asEventTime() = EventDateTime().setDateTime(DateTime(toEpochMilliseconds(), 0))
}
