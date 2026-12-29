package local.phonent

import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FilesTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private fun shared(name: String) = Shared.file(context, name).apply { writeText("content") }

    @Test fun longNamesKeepTheirEnding() {
        val name = Shared.fresh(context, "A very long report title ".repeat(8) + ".pdf").name
        assertTrue(name, name.endsWith(".pdf"))
        assertEquals("application/pdf", Documents.mime(name))
        assertEquals(60, Shared.title(name).length)
        assertEquals("photo.jpg", Shared.title(Shared.fresh(context, "photo.jpg").name))
        assertEquals("file", Shared.title(Shared.fresh(context, "///").name))
        assertTrue(Shared.title(Shared.fresh(context, "Dr. " + "x".repeat(100)).name).length <= 60)
    }

    @Test fun deletingAChatDeletesOnlyItsOwnFiles() {
        val own = shared("a_own.pdf"); val both = shared("a_both.pdf"); val outside = File(context.filesDir, "facts.json").apply { writeText("[]") }
        Chat(1, "One", mutableListOf(Chat.Line("file", own.name), Chat.Line("file", both.name), Chat.Line("file", "../facts.json"))).save(context)
        Chat(2, "Two", mutableListOf(Chat.Line("file", both.name))).save(context)
        assertTrue(Chat.delete(context, 1))
        assertFalse(own.exists())
        assertTrue(both.exists() && outside.exists())
        assertTrue(Chat.delete(context, 2))
        assertFalse(both.exists())
    }

    @Test fun anUnreadableChatKeepsFilesItMayNeed() {
        val file = shared("b_kept.pdf")
        Chat(1, "One", mutableListOf(Chat.Line("file", file.name))).save(context)
        File(context.filesDir, "chats/2.json").writeText("not json")
        assertTrue(Chat.delete(context, 1))
        assertTrue(file.exists())
    }

    @Test fun miniAppsSaveWholeAndIgnoreLeftovers() {
        val long = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa bbb" // The cut falls right after a dash.
        val id = MiniApps.save(context, long, "<html>1</html>", false)
        assertFalse(id, id.endsWith("-"))
        assertEquals("<html>1</html>", MiniApps.read(context, id))
        File(context.filesDir, "apps/other.html.new").writeText("half")
        assertEquals(listOf(id), MiniApps.list(context))
    }

    @Test fun onlyAVagueRequestDeletesTheOnlyReminder() {
        val tools = Tools(context)
        fun cancel(text: String) = tools.run("cancel_reminder", JSONObject().put("text", text))
        Reminders.add(context, "Call the bank", System.currentTimeMillis() + 3_600_000)
        assertTrue(cancel("dentist").startsWith("Failed"))
        assertEquals(1, Reminders.all(context).size)
        assertTrue(cancel("my reminder").startsWith("Reminder deleted"))
        assertTrue(Reminders.all(context).isEmpty())
    }

    @Test fun weatherQuestionsWithoutAPlaceUseTheHomeCity() {
        for (q in listOf("clima hoy", "météo ce soir", "طقس اليوم", "weather tomorrow", "tiempo este fin de semana", "météo aujourd’hui", "weather")) assertEquals(q, "", Web.spot(q, ""))
        assertEquals("Málaga", Web.spot("clima Málaga hoy", ""))
        assertEquals("New York", Web.spot("weather in New York tomorrow?", ""))
        assertEquals("Fès", Web.spot("météo", "Fès"))
    }

    @Test fun anUnsentMessageIsLoggedAsFailed() {
        val log = ActionLog(context)
        log.track("send_whatsapp") { "Written for Sam, but not sent. Tap Send in WhatsApp" }
        assertEquals("Failed", log.history().entries.first().result)
        log.track("send_whatsapp") { "Sent to Sam: Hi, but not sent. yet" }
        assertEquals("Done", log.history().entries.first().result)
    }
}
