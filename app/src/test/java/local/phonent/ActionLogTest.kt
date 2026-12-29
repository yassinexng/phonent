package local.phonent

import java.io.File
import javax.crypto.KeyGenerator
import local.phonent.ActionLog.Kind
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ActionLogTest {
    @get:Rule val folder = TemporaryFolder()
    private val file by lazy { File(folder.root, "actions.log") }
    private val key = KeyGenerator.getInstance("AES").generateKey()
    private val values = mutableMapOf<Pair<Kind, String>, String>()
    private var writes = 0
    private val state = object : ActionLog.State {
        override fun lock(kind: Kind) = kind
        override fun read(kind: Kind, target: String) = values.getValue(kind to target)
        override fun restore(kind: Kind, target: String, before: String) {
            writes++
            values[kind to target] = before
        }
    }
    private fun log() = ActionLog(file, state) { key }

    private data class Change(val tool: String, val kind: Kind, val old: String, val new: String)
    private val changes = listOf(
        Change("add_task", Kind.TASKS, "[]", "[one]"),
        Change("finish_task", Kind.TASKS, "[one]", "[done]"),
        Change("clear_done_tasks", Kind.TASKS, "[done]", "[]"),
        Change("set_reminder", Kind.REMINDERS, "[]", "[later]"),
        Change("cancel_reminder", Kind.REMINDERS, "[later]", "[]"),
        Change("schedule_whatsapp", Kind.REMINDERS, "[]", "[private message]"),
        Change("remember", Kind.FACTS, "[old]", "[new,old]"),
        Change("forget", Kind.FACTS, "[new,old]", "[old]"),
        Change("set_volume", Kind.VOLUME, "11", "7"),
        Change("flashlight", Kind.FLASHLIGHT, "true", "false"),
        Change("create_app", Kind.APP, "", "<html>version one</html>"),
        Change("change_app", Kind.APP, "<html>version one</html>\n<!-- phonent design -->", "version two"),
        Change("delete_app", Kind.APP, "version two", "")
    )

    @Test fun everyChangeRestoresExactlyOnceAcrossReopens() {
        changes.forEachIndexed { index, (tool, kind, old, new) ->
            val target = if (kind == Kind.APP) "sample" else ""
            values[kind to target] = old
            log().track(tool, target = target) { values[kind to target] = new }
            val entry = log().history().entries.first()
            assertEquals(tool, kind, entry.kind)
            assertEquals("Undone", log().undo(entry.id))
            assertEquals(old, state.read(kind, target))
            values[kind to target] = new
            assertEquals("Already undone", log().undo(entry.id))
            assertEquals(new, state.read(kind, target))
            assertEquals(index + 1, writes)
        }
    }

    @Test fun laterExternalChangesBlockEveryUndo() {
        for ((tool, kind, old, new) in changes) {
            values[kind to ""] = old
            log().track(tool) { values[kind to ""] = new }
            val id = log().history().entries.first().id
            values[kind to ""] = "later"
            assertTrue(tool, log().undo(id).startsWith("Changed"))
            assertEquals("later", state.read(kind, ""))
        }
        assertEquals(0, writes)
    }

    @Test fun sameValueFromLaterActionsStillBlocksUndoUntilUnwound() {
        val volume = Kind.VOLUME to ""
        values[volume] = "3"
        for (level in listOf("7", "9", "7")) log().track("set_volume") { values[volume] = level }
        val entries = log().history().entries
        assertTrue(log().undo(entries.last().id).startsWith("Changed"))
        for (entry in entries) assertEquals("Undone", log().undo(entry.id))
        assertEquals("3", values[volume])
    }

    @Test fun unexpectedDeviceReadingIsNotClaimedAsOurChange() {
        val volume = Kind.VOLUME to ""
        values[volume] = "3"
        log().track("set_volume", expected = "7") { values[volume] = "8" }
        val entry = log().history().entries.single()
        assertEquals(Kind.NONE, entry.kind)
        log().undo(entry.id)
        assertEquals("8", values[volume])
        assertEquals(0, writes)
    }

    @Test fun cutAppendPreservesCommittedPrefixAndAllowsFurtherWrites() {
        log().track("phone_status") { "ok" }
        val prefix = file.readText()
        log().track("set_timer") { "ok" }
        assertTrue(file.readText().startsWith(prefix))
        file.writeText(file.readText().dropLast(5))
        log().track("set_alarm") { "ok" }
        val entries = log().history().entries
        assertEquals(listOf("set_alarm", "phone_status"), entries.map { it.tool })
        assertTrue(log().undo(entries.first().id).contains("Clock → Alarms"))
        assertEquals(0, writes)
    }

    @Test fun boundIsPersistentAndClearAndDeleteEraseEntries() {
        val log = log()
        log.track("set_timer") { "ok" }
        val oldest = log.history().entries.single()
        repeat(499) { log.track("read_tasks") { "ok" } }
        assertNull(log.history().note)
        log.track("set_alarm") { "ok" }
        val history = log().history()
        assertEquals(500, history.entries.size)
        assertNotNull(history.note)
        assertFalse(file.readText().contains(oldest.id))
        val id = history.entries[100].id
        log.delete(id)
        assertFalse(file.readText().contains(id))
        assertEquals(499, log().history().entries.size)
        log.clear()
        assertTrue(log().history().entries.isEmpty())
        assertNull(log().history().note)
        assertEquals(0L, file.length())
    }

    @Test fun privateTextNeverAppearsInDefaultResultsOrUndoDataInPlainText() {
        val secret = "private fact, message and contact"
        values[Kind.FACTS to ""] = secret
        log().track("forget") { values[Kind.FACTS to ""] = "[]"; "Forgotten: $secret" }
        log().track("write_message") { secret }
        log().track("dial", ActionLog.Source.WIDGET) { "Failed: $secret" }
        log().track(secret) { secret }
        val entries = log().history().entries
        assertFalse(entries.toString().contains(secret))
        assertFalse(file.readText().contains(secret))
        assertEquals("unknown", entries.first().tool)
        assertTrue(entries[1].failed)
        assertEquals(ActionLog.Source.WIDGET, entries[1].source)
        assertTrue(entries[1].time > 0)
        assertEquals("Undone", log().undo(entries.last().id))
        assertEquals(secret, values[Kind.FACTS to ""])
        log().track("write_email", privateResults = true) { "$secret\nsecond line" }
        assertEquals(secret, log().history().entries.first().result)
    }

    @Test fun failureIsLoggedWithoutRepeatingOrSwallowingTheAction() {
        var calls = 0
        assertThrows(IllegalStateException::class.java) {
            log().track<Unit>("write_email") { calls++; error("private error") }
        }
        assertEquals(1, calls)
        val e = log().history().entries.single()
        assertTrue(e.failed)
        assertEquals("Failed", e.result)
        assertEquals("Nothing to undo", log().undo(e.id))
    }
}
