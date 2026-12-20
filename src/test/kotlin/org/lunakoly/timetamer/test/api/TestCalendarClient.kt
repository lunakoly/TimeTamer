package org.lunakoly.timetamer.test.api

import com.google.api.client.json.gson.GsonFactory
import com.google.api.client.testing.http.MockHttpTransport
import com.google.api.client.testing.http.MockLowLevelHttpRequest
import com.google.api.client.testing.http.MockLowLevelHttpResponse
import com.google.api.services.calendar.Calendar
import com.google.api.services.calendar.model.Event
import org.lunakoly.timetamer.calendar.ACCESS_ROLE_FIELD
import org.lunakoly.timetamer.calendar.GoogleCalendar

class TestCalendarClient : MockHttpTransport() {
    private val json = GsonFactory.getDefaultInstance()
    private var response = MockLowLevelHttpResponse()

    val calendar = GoogleCalendar(
        Calendar.Builder(this, json, null).setApplicationName("Test").build()
    )

    lateinit var method: String
        private set
    lateinit var request: MockLowLevelHttpRequest
        private set

    val event: Event get() = json.fromString(request.contentAsString, Event::class.java)

    fun respondWithAccessRole(role: String) = respond(200, """{"$ACCESS_ROLE_FIELD":"$role"}""")

    fun respond(status: Int, body: String = "{}") {
        response = MockLowLevelHttpResponse()
            .setStatusCode(status)
            .setContentType("application/json")
            .setContent(body)
    }

    override fun buildRequest(method: String, url: String): MockLowLevelHttpRequest {
        this.method = method
        request = MockLowLevelHttpRequest(url).setResponse(response)
        return request
    }
}
