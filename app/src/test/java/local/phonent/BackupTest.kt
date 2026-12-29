package local.phonent

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import javax.crypto.AEADBadTagException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.runners.Enclosed
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(Enclosed::class)
class BackupTest {
    class Frames {
        private val password = "test only 🔒".toCharArray()

        private fun archive(): ByteArray {
            val bytes = ByteArrayOutputStream()
            val out = DataOutputStream(bytes)
            val frames = BackupFrames.start(out, password)
            repeat(3) { frames.write(out, ByteArray(32) { b -> (b + it).toByte() }) }
            frames.write(out, ByteArray(0))
            return bytes.toByteArray()
        }

        private fun read(bytes: ByteArray) {
            val input = DataInputStream(bytes.inputStream())
            val frames = BackupFrames.open(input, password)
            while (frames.read(input).isNotEmpty()) Unit
        }

        @Test fun freshSaltAndBoundedHeader() {
            val a = archive()
            val b = archive()
            assertFalse(a.copyOfRange(20, 36).contentEquals(b.copyOfRange(20, 36)))
            assertTrue(ByteBuffer.wrap(a).getInt(12) >= 600_000)
            for (offset in listOf(12, 16, 48)) {
                val bad = a.clone()
                ByteBuffer.wrap(bad).putInt(offset, Int.MAX_VALUE)
                assertThrows(IllegalArgumentException::class.java) { read(bad) }
            }
        }

        @Test fun reorderedOrRepeatedEvenWithCorrectRecordNumbers() {
            val data = archive()
            val first = 44 + 8
            val second = first + 32 + 16 + 8
            val repeated = data.clone()
            data.copyInto(repeated, second, first, first + 48)
            assertThrows(AEADBadTagException::class.java) { read(repeated) }
            val swapped = repeated.clone()
            data.copyInto(swapped, first, second, second + 48)
            assertThrows(AEADBadTagException::class.java) { read(swapped) }
            assertThrows(IllegalArgumentException::class.java) { read(data + data) }
        }
    }

    @RunWith(RobolectricTestRunner::class)
    @Config(sdk = [36])
    class Storage {
        private val c: Context get() = RuntimeEnvironment.getApplication()
        private val password = "temporary test value".toCharArray()
        private fun prefs(name: String) = c.getSharedPreferences(name, 0)
        private fun file(path: String) = File(c.filesDir, path).also { it.parentFile!!.mkdirs() }
        private fun save(): ByteArray = ByteArrayOutputStream().also { Backup.write(c, password, it) }.toByteArray()
        private fun restore(bytes: ByteArray) = Backup.restore(c, password, bytes.inputStream())
        private fun clean() = assertFalse(c.filesDir.list()!!.any { it.startsWith(".restore-") })

        @Test fun roundTripReplacesManagedDataAndPreservesOrderAndUnknownSettings() {
            val content = ByteArray(BackupFrames.SIZE * 3 + 7) { (it * 31).toByte() }
            val photo = Shared.fresh(c, "épreuve 2.jpg").apply { writeBytes(content) }
            val empty = Shared.fresh(c, "empty.txt").apply { createNewFile() }
            Memory.add(c, "a fact")
            Memory.set(c, mapOf("about" to "نص"))
            Chat(45L, "title", mutableListOf(Chat.Line("me", "hello"))).save(c)
            val chat = file("chats/45.json")
            assertTrue(chat.setLastModified(1_700_000_000_000L))
            MiniApps.save(c, "test app", "<html>test</html>", replace = true)
            file("reminders.json").writeText("""[{"id":1,"at":1234,"text":"call"}]""")
            file("tasks.json").writeText("""[{"list":"Today","text":"read","done":true}]""")
            file("usage.json").writeText("""{"chats":{"45":123},"days":{"2026-01-01":{"in":5,"out":3,"cost":1.25}}}""")
            Options.note(c, "short answers")
            Options.set(c, Options.tone, 2)
            prefs("look").edit().putStringSet("seen", setOf("a", "b")).putBoolean("light", true).commit()
            prefs("web").edit().putInt("mode", 2).commit()
            prefs("tasks").edit().putInt("tab", 1).commit()
            prefs("voice").edit().putString("language", "fr-FR").commit()
            prefs("vibe").edit().putString("wallpaper", "light-test.jpg").commit()
            prefs("pace").edit().putFloat("rate", 42f).commit()
            prefs("pace_api").edit().putFloat("size", 100f).commit()
            val bytes = save()

            for (name in listOf("options", "look", "web", "tasks", "voice", "vibe", "pace", "pace_api")) {
                prefs(name).edit().clear().commit()
            }
            prefs("profile").edit().putString("name", "later").putString("unknown", "keep").commit()
            for (path in listOf("facts.json", "usage.json", "reminders.json", "tasks.json", "apps/test-app.html")) {
                assertTrue(file(path).delete())
            }
            photo.delete(); empty.delete(); chat.delete()
            file("chats/9.json").writeText("obsolete")
            file("untouched").writeText("keep")
            restore(bytes)
            assertArrayEquals(content, photo.readBytes())
            assertTrue(empty.isFile && empty.length() == 0L)
            assertEquals("hello", Chat.open(c, Chat.list(c).single().id)!!.lines.single().text)
            assertEquals(1_700_000_000_000L, chat.lastModified())
            assertFalse(file("chats/9.json").exists())
            assertEquals("keep", file("untouched").readText())
            assertEquals("<html>test</html>", MiniApps.read(c, "test app"))
            assertEquals("a fact", Memory.facts(c).single())
            assertEquals("نص", Memory.get(c, "about"))
            assertEquals("", Memory.get(c, "name"))
            assertEquals("keep", Memory.get(c, "unknown"))
            assertEquals("call", Reminders.all(c).single().text)
            assertTrue(Tasks.all(c).single().done)
            assertEquals(123, Usage.chat(c, 45L))
            assertEquals(2, Options.get(c, Options.tone))
            assertTrue(Options.style(c).contains("short answers"))
            assertEquals(setOf("a", "b"), prefs("look").getStringSet("seen", null))
            assertTrue(prefs("look").getBoolean("light", false))
            assertEquals(Web.Mode.OFF, Web.mode(c))
            assertEquals(1, Tasks.current(c))
            assertEquals("fr-FR", prefs("voice").getString("language", null))
            assertEquals("light-test.jpg", prefs("vibe").getString("wallpaper", null))
            assertEquals(42f, prefs("pace").getFloat("rate", 0f), 0f)
            assertEquals(100f, prefs("pace_api").getFloat("size", 0f), 0f)
            clean()
        }

        @Test fun evenDecryptedRecordsExcludeKeysTokensModelsAndUnknownStores() {
            val sentinel = "excluded-test-marker"
            val keys = mapOf("api" to "key", "mcp" to "servers_v1", "options" to "model",
                "profile" to "unexpected", "other" to "data")
            for ((name, k) in keys) prefs(name).edit().putString(k, sentinel).commit()
            file("model.litertlm").writeText(sentinel)
            Shared.fresh(c, "model.litertlm").writeText(sentinel)
            file("apps/secret.xml").writeText(sentinel)
            file("chats/secret.json").writeText(sentinel)
            file("api.xml").writeText(sentinel)
            Memory.set(c, mapOf("about" to "included-test-marker"))
            val bytes = save()
            assertFalse(bytes.toString(Charsets.ISO_8859_1).contains("included-test-marker"))
            val input = DataInputStream(bytes.inputStream())
            val frames = BackupFrames.open(input, password)
            val settings = frames.read(input).toString(Charsets.ISO_8859_1)
            assertTrue(settings.contains("included-test-marker"))
            assertFalse(settings.contains(sentinel))
            assertTrue(frames.read(input).isEmpty())
            for ((name, k) in keys) prefs(name).edit().putString(k, "local").commit()
            restore(bytes)
            for ((name, k) in keys) assertEquals("local", prefs(name).getString(k, null))
        }

        @Test fun wrongPasswordHeaderMiddleEndCutAndNewVersionLeaveDataAlone() {
            Shared.fresh(c, "archive.pdf").writeBytes(ByteArray(BackupFrames.SIZE * 2))
            val bytes = save()
            Memory.add(c, "keep")
            assertThrows(Backup.Failure::class.java) { Backup.restore(c, charArrayOf('x'), bytes.inputStream()) }
            for (offset in listOf(0, 20, 43, bytes.size / 2, bytes.lastIndex)) {
                val bad = bytes.clone()
                bad[offset] = (bad[offset].toInt() xor 1).toByte()
                assertThrows(Backup.Failure::class.java) { restore(bad) }
            }
            // Cut inside a data record, at a record boundary, or inside the last tag.
            for (cut in listOf(bytes.size / 2, bytes.size - 24, bytes.lastIndex)) {
                assertThrows(Backup.Failure::class.java) { restore(bytes.copyOf(cut)) }
            }
            val future = bytes.clone()
            ByteBuffer.wrap(future).putInt(8, 2)
            val e = assertThrows(Backup.Failure::class.java) { restore(future) }
            assertTrue(e.message!!.contains("newer"))
            assertEquals("keep", Memory.facts(c).single())
            clean()
        }

        @Test fun authenticatedBadPathsHugeSizesDuplicatesAndInvalidJsonAreRejectedBeforeSwap() {
            val input = DataInputStream(save().inputStream())
            val settings = BackupFrames.open(input, password).read(input)
            Memory.add(c, "keep")
            fun reject(path: String, size: Long, copies: Int = 1) {
                val bytes = ByteArrayOutputStream()
                val out = DataOutputStream(bytes)
                val frames = BackupFrames.start(out, password)
                frames.write(out, settings)
                repeat(copies) {
                    val meta = ByteArrayOutputStream()
                    DataOutputStream(meta).apply { writeUTF(path); writeLong(123L); writeLong(size) }
                    frames.write(out, meta.toByteArray())
                    if (size == 2L) frames.write(out, "{}".toByteArray())
                }
                frames.write(out, ByteArray(0))
                assertThrows(Backup.Failure::class.java) { restore(bytes.toByteArray()) }
                assertEquals("keep", Memory.facts(c).single())
                clean()
            }
            reject("shared/../../outside", 0)
            reject("/facts.json", 0)
            reject("shared/abc_..\\escape", 0)
            reject("shared/abc_big.jpg", Long.MAX_VALUE)
            reject("shared/abc_empty.txt", 0, 2)
            reject("facts.json", 2)
        }

        @Test fun linkedDestinationIsNeverFollowed() {
            val attachment = Shared.fresh(c, "test.txt").apply { writeText("new") }
            val bytes = save()
            assertTrue(attachment.delete())
            val other = file("other").apply { writeText("keep") }
            Files.createSymbolicLink(attachment.toPath(), other.toPath())
            assertThrows(Backup.Failure::class.java) { restore(bytes) }
            assertThrows(Backup.Failure::class.java) { save() }
            assertEquals("keep", other.readText())
            clean()
        }

        @Test fun lowSpaceAndMidSwapFailureKeepOldFilesAndPreferences() {
            Memory.add(c, "new")
            Memory.set(c, mapOf("job" to "new"))
            file("tasks.json").writeText("[]")
            val bytes = save()
            Memory.set(c, mapOf("job" to "old"))
            file("facts.json").writeText("[\"old\"]")
            file("tasks.json").writeText("old tasks")
            val low = assertThrows(Backup.Failure::class.java) {
                Backup.restore(c, password, bytes.inputStream(), { 4L * 1024 * 1024 }, File::renameTo)
            }
            assertTrue(low.message!!.contains("space"))
            assertEquals("old", Memory.facts(c).single())
            var installed = 0
            assertThrows(Backup.Failure::class.java) {
                Backup.restore(c, password, bytes.inputStream(), { Long.MAX_VALUE }) { from, to ->
                    if (to.parentFile == c.filesDir && ++installed == 2) false else from.renameTo(to)
                }
            }
            assertEquals(2, installed)
            assertEquals("old", Memory.facts(c).single())
            assertEquals("old tasks", file("tasks.json").readText())
            assertEquals("old", Memory.get(c, "job"))
            clean()
        }
    }
}
