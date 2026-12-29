package local.phonent

import android.app.AlarmManager
import android.app.NotificationManager
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

/** Android 12, where the person can refuse exact alarms. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class RemindersTest {
    private val c get() = RuntimeEnvironment.getApplication()
    private val notifications get() = shadowOf(c.getSystemService(NotificationManager::class.java))
    private val soon = System.currentTimeMillis() + 3_600_000
    private fun alarms() = shadowOf(c.getSystemService(AlarmManager::class.java)).scheduledAlarms

    @Before fun allowed() = notifications.setNotificationsEnabled(true)

    @Test fun refusedExactAlarmsStillRing() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val item = Reminders.add(c, "Stretch", soon)
        assertEquals(listOf(item), Reminders.all(c))
        assertEquals(1, alarms().size)
        Reminders.snooze(c, item.id)
        assertEquals(1, Reminders.all(c).size)
        assertEquals(1, alarms().size)
    }

    @Test fun blockedNotificationsAreStillReported() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        notifications.setNotificationsEnabled(false)
        assertEquals(Reminders.BLOCKED, assertThrows(IllegalStateException::class.java) { Reminders.add(c, "Stretch", soon) }.message)
        assertEquals(0, Reminders.all(c).size)
    }

    @Test fun openingTheAppSetsLostAlarmsAgain() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        // Saved, but the system dropped the alarms. The first one already came.
        File(c.filesDir, "reminders.json").writeText("""[{"id":1,"text":"Came","at":1000},{"id":2,"text":"Missed","at":2000},{"id":3,"text":"Later","at":$soon}]""")
        Reminders.ring(c, 1)
        Reminders.opened(c)
        assertEquals(2, alarms().size)
        assertEquals(3, Reminders.all(c).size)
    }
}
