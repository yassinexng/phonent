package local.phonent

import java.time.LocalDate
import java.time.ZoneId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReminderWordsTest {
    private val app get() = RuntimeEnvironment.getApplication()

    private fun use(language: String) {
        Options.set(app, Options.language, Words.codes.indexOf(language))
        Words.load(app)
    }

    @After fun reset() = use("")

    @Test fun timesAreInTheLanguageOfTheSentenceAroundThem() {
        val noon = LocalDate.now().atTime(12, 5).atZone(ZoneId.systemDefault())
        val today = noon.toInstant().toEpochMilli()
        val tomorrow = noon.plusDays(1).toInstant().toEpochMilli()
        val expected = mapOf(
            "en" to listOf("today at 12:05", "tomorrow at 12:05"),
            "fr" to listOf("aujourd’hui à 12:05", "demain à 12:05"),
            "ar" to listOf("اليوم الساعة 12:05", "غدًا الساعة 12:05"),
            "es" to listOf("hoy a las 12:05", "mañana a las 12:05"))
        for ((language, times) in expected) {
            use(language)
            assertEquals(times, listOf(Reminders.say(today), Reminders.say(tomorrow)))
            assertTrue(Reminders.say(noon.plusDays(9).toInstant().toEpochMilli()).endsWith("12:05"))
            val said = Words.say("I'll remind you ${Reminders.say(today)}: Tea")
            assertTrue(said, times[0] in said && said.endsWith("Tea") && ("remind you" in said) == (language == "en"))
        }
    }
}
