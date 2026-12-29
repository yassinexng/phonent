package local.phonent

import java.time.LocalDateTime
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SoonTest {
    private val now = LocalDateTime.parse("2026-12-29T08:28:05")
    private fun send(request: String, text: String = "hello", time: String? = "2026-12-29T10:28") =
        Checks.soon("send_whatsapp", JSONObject().put("person", "Sam").put("text", text).apply { time?.let { put("time", it) } }, request, now)

    @Test fun minutesAreNotHours() = assertEquals("2026-12-29T08:30", send("Send a message in WhatsApp to Sam: hello, in 2 minutes").getString("time"))

    @Test fun everyLanguageAndForm() {
        for ((words, time) in mapOf("in 45 min" to "2026-12-29T09:13", "in an hour" to "2026-12-29T09:28", "in 1.5 hours" to "2026-12-29T09:58",
            "in 1 hour and 30 minutes" to "2026-12-29T09:58", "in half an hour" to "2026-12-29T08:58", "dans 2 minutes" to "2026-12-29T08:30", "dans 1 heure" to "2026-12-29T09:28",
            "en 10 minutos" to "2026-12-29T08:38", "dentro de 3 horas" to "2026-12-29T11:28", "بعد 5 دقائق" to "2026-12-29T08:33", "بعد دقيقتين" to "2026-12-29T08:30", "بعد ساعتين" to "2026-12-29T10:28", "in 24 hours" to "2026-12-30T08:28"))
            assertEquals(words, time, send("WhatsApp Sam $words: hello").getString("time"))
    }

    @Test fun aMissingTimeIsFilledIn() = assertEquals("2026-12-29T08:30", send("in 2 minutes send hello to Sam", time = null).getString("time"))

    @Test fun wordsInsideTheMessageAreNotATime() {
        val said = send("Tell Sam I'm there in 5 minutes", "I'm there in 5 minutes", null)
        assertFalse(said.has("time"))
    }

    @Test fun clockTimesAndTwoTimesAreLeftAlone() {
        assertEquals("2026-12-29T18:00", send("WhatsApp Sam at 18:00: hello", time = "2026-12-29T18:00").getString("time"))
        assertEquals("2026-12-29T18:00", send("in 2 minutes or in 5 minutes", time = "2026-12-29T18:00").getString("time"))
    }

    @Test fun remindersAlarmsAndEvents() {
        val reminder = Checks.soon("set_reminder", JSONObject().put("text", "call").put("time", "2026-12-29T10:28"), "remind me to call in 2 minutes", now)
        assertEquals(2.0, reminder.getDouble("in_minutes"), 0.0); assertFalse(reminder.has("time"))
        assertEquals("08:48", Checks.soon("set_alarm", JSONObject().put("time", "20:28"), "wake me in 20 minutes", now).getString("time"))
        assertEquals("2026-12-29T10:28", Checks.soon("add_event", JSONObject().put("title", "Tea").put("start", "2026-12-29T08:30"), "tea in 2 hours", now).getString("start"))
    }
}
