package local.phonent

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChatTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private fun file(id: Long) = File(context.filesDir, "chats").apply { mkdirs() }.resolve("$id.json")

    @Test fun allChatsAreReachableSearchableAndDeletable() {
        val ids = (1L..200L).toList()
        for (id in ids) {
            val reply = if (id == 1L) "Oldest needle" else "Another reply"
            Chat(id, "Topic #$id", mutableListOf(Chat.Line("me", "Shared question"), Chat.Line("it", reply))).save(context)
            assertTrue(file(id).setLastModified(1_700_000_000_000L + id * 1000))
        }
        val all = Chat.list(context)
        assertEquals(ids.reversed(), all.map { it.id })
        assertEquals(file(1).lastModified(), all.last().date)
        assertEquals("Topic #1", all.last().title)
        assertEquals("Oldest needle", Chat.open(context, all.last().id)!!.lines.last().text)
        assertEquals(1L, Chat.search(context, "NEEDLE").single().id)
        assertEquals(200L, Chat.search(context, "topic #200").single().id)
        assertEquals(ids.reversed(), Chat.search(context, "shared").map { it.id })
        for (entry in all) assertTrue(Chat.delete(context, entry.id))
        assertTrue(Chat.list(context).isEmpty())
    }

    @Test fun unreadableFilesStayVisibleAndDeletable() {
        file(1).writeText("not json")
        file(2).writeText("""{"title":"Truncated","lines":[["me","part"""")
        file(3).writeText("""{"title":"Still here","lines":[["me","hello"]]}""")
        file(3).resolveSibling("3.json.new").writeText("unfinished swap")
        val all = Chat.list(context)
        assertEquals(3, all.size)
        assertEquals(setOf(1L, 2L), all.filter { it.title == null }.map { it.id }.toSet())
        for (id in listOf(1L, 2L)) {
            assertNull(Chat.open(context, id))
            assertTrue(Chat.delete(context, id))
        }
        assertEquals("Still here", Chat.list(context).single().title)
    }

    @Test fun olderLinesWithoutOptionalFieldsOpen() {
        file(7).writeText("""{"title":"Before","lines":[["me","question"],["it","answer","thought"]]}""")
        val chat = Chat.open(context, 7)!!
        assertEquals("Before", chat.title)
        assertEquals(listOf("question" to "answer"), chat.recent())
        assertEquals("", chat.lines.first().thought)
        assertEquals("thought", chat.lines.last().thought)
        assertEquals("", chat.lines.last().mark)
    }

    @Test fun savingPreservesEveryField() {
        val line = Chat.Line("it", "answer\nwith \\ and \"quotes\"", "reason".repeat(1000), "reference")
        val chat = Chat(42, "A \"title\"\n🌍", mutableListOf(line))
        chat.save(context)
        assertEquals(chat.title, Chat.list(context).single().title)
        val restored = Chat.open(context, chat.id)!!
        assertEquals(chat.id, restored.id)
        assertEquals(chat.title, restored.title)
        val saved = restored.lines.single()
        assertEquals(line.kind, saved.kind)
        assertEquals(line.text, saved.text)
        assertEquals(line.thought, saved.thought)
        assertEquals(line.mark, saved.mark)
        assertTrue(Chat.search(context, "reason").isEmpty())
        assertTrue(Chat.search(context, "reference").isEmpty())
    }
}
