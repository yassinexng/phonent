package local.phonent

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** One test for each problem the safety review found that can be shown without a phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReviewTest {
    private val c get() = RuntimeEnvironment.getApplication()
    private val password get() = "correct horse".toCharArray()
    private fun save() = ByteArrayOutputStream().also { Backup.write(c, password, it) }.toByteArray()

    @Test fun toolChoicesSurviveABackup() {
        Access.set(c, "flashlight", Access.Mode.ASK)
        val file = save()
        Access.set(c, "flashlight", Access.Mode.OFF)
        Backup.restore(c, password, ByteArrayInputStream(file))
        assertEquals(Access.Mode.ASK, Access.mode(c, "flashlight"))
    }

    @Test fun aRestoreCutOffHalfwayIsPutBack() {
        Tasks.add(c, "new life", Tasks.lists.first())
        val before = File(c.filesDir, "tasks.json").readText()
        val temp = File(c.filesDir, ".restore-test")
        // The phone stopped after the old file moved out and the backup's file moved in.
        File(temp, "old").mkdirs(); File(temp, "new").mkdirs()
        File(c.filesDir, "tasks.json").renameTo(File(temp, "old/tasks.json"))
        File(c.filesDir, "tasks.json").writeText("[]")
        val settings = Backup::class.java.declaredMethods.first { it.name == "snapshot" }.apply { isAccessible = true }.invoke(Backup, c)
        val bytes = Backup::class.java.declaredMethods.first { it.name == "encode" }.apply { isAccessible = true }.invoke(Backup, settings) as ByteArray
        File(temp, "settings").writeBytes(bytes); File(temp, "moving").writeText("tasks.json")
        Backup.recover(c)
        assertEquals(before, File(c.filesDir, "tasks.json").readText())
        assertFalse(temp.exists())
    }

    @Test fun anUnstartedRestoreIsOnlyCleanedUp() {
        Tasks.add(c, "stay", Tasks.lists.first())
        val before = File(c.filesDir, "tasks.json").readText()
        File(c.filesDir, ".restore-x/new").mkdirs()
        Backup.recover(c)
        assertEquals(before, File(c.filesDir, "tasks.json").readText())
        assertFalse(File(c.filesDir, ".restore-x").exists())
    }

    @Test fun creatingNeverReplacesAnApp() {
        MiniApps.save(c, "Task Pad", "<html>mine</html>", replace = false)
        assertTrue(MiniApps.taken(c, "Task-Pad"))
        assertThrows(IllegalStateException::class.java) { MiniApps.save(c, "Task-Pad", "<html>other</html>", replace = false) }
        assertEquals("<html>mine</html>", MiniApps.read(c, "task-pad"))
    }

    @Test fun oldChangesCannotBeUndoneAfterARestore() {
        val log = ActionLog(c)
        log.track("add_task") { Tasks.add(c, "one", Tasks.lists.first()) }
        log.expire()
        assertTrue(log.history().entries.all { it.kind == ActionLog.Kind.NONE })
    }
}
