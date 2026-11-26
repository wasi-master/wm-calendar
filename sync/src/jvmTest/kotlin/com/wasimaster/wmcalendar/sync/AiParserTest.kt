package com.wasimaster.wmcalendar.sync

import com.wasimaster.wmcalendar.sync.ai.AiParser
import com.wasimaster.wmtranslate.engine.ai.ChatEvent
import com.wasimaster.wmtranslate.engine.ai.ChatModel
import com.wasimaster.wmtranslate.engine.ai.ChatRequest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone

class AiParserTest {
    @Test fun readsAnAnswerEvenWithChatterAroundIt() = runTest {
        val model = object : ChatModel {
            override val model = "fake"
            override fun stream(request: ChatRequest) = flowOf(
                ChatEvent.Text("Sure:\n```json\n{\"title\":\"Dentist\",\"start\":\"2026-11-27T15:30\","),
                ChatEvent.Text("\"end\":\"\",\"allDay\":false,\"location\":\"Main St\",\"rrule\":\"\",\"reminders\":[30]}\n```"),
            )
            override suspend fun models() = emptyList<String>()
        }
        val e = AiParser(model).parse("dentist fri 3:30", LocalDateTime(2026, 11, 23, 10, 0), TimeZone.UTC, "en")
        assertEquals("Dentist", e.title)
        assertEquals(LocalDateTime(2026, 11, 27, 15, 30), e.start)
        assertEquals("Main St", e.location)
        assertEquals(listOf(30), e.reminders)
        assertEquals(null, e.rrule)
    }
}
