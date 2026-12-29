package local.phonent

import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** Windows JVM integration. Use the scanned private endpoint, never Computer.tunnel. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PcConnectionTest {
    private fun config(uri: Uri): ApiConfig {
        val offer = checkNotNull(Computer.read(uri))
        assertEquals("Café & tea/1", offer.model)
        return ApiConfig(offer.address, offer.model, offer.key, 0.0, 0.0, 0.0, 0.0, offer.cert)
    }

    private fun ask(c: ApiConfig, question: String): String {
        val user = JSONObject().put("role", "user").put("content", question)
        return Api.stream(c, JSONArray().put(user), JSONArray(), 0.5, 32, {}, {}).text
    }

    private fun View.labels(): List<TextView> = when (this) {
        is TextView -> listOf(this)
        is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).labels() }
        else -> emptyList()
    }

    // The activity, not Api, supplies the network and firewall advice.
    private fun offline(uri: Uri) {
        Look.prefs(RuntimeEnvironment.getApplication()).edit().putBoolean("welcomed", true).commit()
        Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_VIEW, uri)).setup()
        val sheet = checkNotNull(ShadowDialog.getLatestDialog())
        sheet.window!!.decorView.labels().single { it.text.toString() == "Connect" }.performClick()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(35)
        while (System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            val error = ShadowDialog.getLatestDialog()
            if (error != null && error !== sheet && error.isShowing) {
                val text = error.window!!.decorView.labels().map { it.text.toString() }
                assertTrue("Not connected" in text && Computer.unavailable in text && "Try again" in text)
                return
            }
            Thread.sleep(50)
        }
        fail("No connection failure dialog")
    }

    @Test fun decodedOffer() {
        val file = File.createTempFile("offer", ".txt")
        val driver = ProcessBuilder("python", "tests/pc_connection.py", "dist/Phonent.exe", file.absolutePath)
            .directory(File(System.getenv("GITHUB_WORKSPACE"))).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        try {
            val status = driver.inputStream.bufferedReader()
            val commands = driver.outputStream.bufferedWriter()
            fun done(stage: String) { commands.write("$stage\n"); commands.flush() }
            fun scan(): Uri {
                assertEquals("ready", status.readLine())
                return Uri.parse(file.readText())
            }

            val first = scan()
            val old = config(first)
            assertEquals(listOf(old.model), Api.models(old))
            assertEquals("Sapphire sunrise", ask(old, "Why is the sky blue"))
            val wrong = (if (old.cert.startsWith('A')) "B" else "A") + old.cert.drop(1)
            val bad = config(Uri.parse(first.toString().replace(old.cert, wrong)))
            val mismatch = assertThrows(Computer.ScanAgain::class.java) { Api.models(bad) }
            assertEquals(Computer.changed, mismatch.message)
            done("paired")

            val second = scan()
            val current = config(second)
            val stale = assertThrows(IOException::class.java) { ask(old, "Why is grass green") }
            assertTrue(stale.message.orEmpty().contains("rejected the API key"))
            assertEquals(listOf(current.model), Api.models(current))
            assertEquals("Emerald meadow", ask(current, "Why is grass green"))
            done("rotated")

            check(scan() == second)
            assertThrows(IOException::class.java) { ask(current, "Why is snow white") }
            offline(second)
            done("offline")

            check(scan() == second)
            assertEquals("Ivory mountain", ask(current, "Why is snow white"))
            done("resumed")
            assertTrue(driver.waitFor(60, TimeUnit.SECONDS))
            assertEquals(0, driver.exitValue())
        } finally {
            driver.outputStream.close()
            if (!driver.waitFor(30, TimeUnit.SECONDS)) driver.destroyForcibly()
            file.delete()
        }
    }
}
