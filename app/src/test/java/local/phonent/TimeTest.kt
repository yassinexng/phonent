package local.phonent

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TimeTest {
    private val now = LocalDateTime.parse("2026-03-10T15:00")
    private val tools get() = Tools(RuntimeEnvironment.getApplication())
    private fun at(time: String) = LocalDateTime.ofInstant(Instant.ofEpochMilli(tools.at(time, now)), ZoneId.systemDefault()).toString()

    @Test fun laterTodayStays() = assertEquals("2026-03-10T16:30", at("2026-03-10T16:30"))
    @Test fun passedClockTimeMovesToTomorrow() = assertEquals("2026-03-11T09:00", at("2026-03-10T09:00"))
    @Test fun pastDateIsAQuestion() {
        val e = assertThrows(IllegalArgumentException::class.java) { at("2026-03-09T16:00") }
        assertTrue(e.message!!.contains("Ask the user"))
    }
}
