package local.phonent

import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ComputerTest {
    private val address = "https://192.168.1.5:8765/v1"
    private val key = "ab_-".repeat(8)
    private val model = "Test / small:1"
    private val cert = "Xy_-".repeat(10) + "12A"
    private fun link(base: String = address, token: String = key, name: String = model, pin: String = cert) =
        "phonent://connect?address=${Uri.encode(base)}&key=${Uri.encode(token)}&model=${Uri.encode(name)}&cert=${Uri.encode(pin)}"

    @Test fun goodLink() {
        for (ip in listOf("192.168.1.5", "10.0.0.1", "172.16.0.1", "172.31.255.254")) {
            val base = "https://$ip:8765/v1"
            val offer = Computer.read(Uri.parse(link(base)))!!
            assertEquals(base, offer.address)
            assertEquals(key, offer.key)
            assertEquals(model, offer.model)
            assertEquals(cert, offer.cert)
        }
    }

    @Test fun onlyPrivateHttpsWithPortAndExactPath() {
        for (base in listOf("http://10.0.0.1:80/v1", "https://user@10.0.0.1:80/v1", "https://10.0.0.1/v1",
            "https://172.32.0.1:80/v1", "https://203.0.113.1:80/v1", "https://10.0.0.256:80/v1",
            "https://10.0.0.1:65536/v1", "https://localhost:8765/v1", "$address/", "$address?extra=1", "$address#fragment")) {
            assertNull(Computer.read(Uri.parse(link(base))))
        }
    }

    @Test fun exactLinkAndParameters() {
        val good = link()
        for (bad in listOf(good.replace("phonent:", "https:"), good.replace("connect", "user@connect"),
            good.replace("connect", "other"), good.replace("&key=$key", ""), "$good&extra=1",
            good.substringBefore("&cert="), "$good&cert=$cert", good.replace("&cert=", "&key="),
            "$good&model=a", "$good&key=$key", "$good&address=${Uri.encode(address)}", "$good#fragment")) {
            assertNull(Computer.read(Uri.parse(bad)))
        }
    }

    @Test fun valueLimits() {
        for (token in listOf("a".repeat(15), "a".repeat(129), "$key+")) assertNull(Computer.read(Uri.parse(link(token = token))))
        for (name in listOf("", "a".repeat(201), "a\nb", "a\u202eb")) assertNull(Computer.read(Uri.parse(link(name = name))))
        for (pin in listOf("", cert.drop(1), cert + "A", "$cert=", "+" + cert.drop(1), "/" + cert.drop(1)))
            assertNull(Computer.read(Uri.parse(link(pin = pin))))
        assertNotNull(Computer.read(Uri.parse(link(token = "a".repeat(128), name = "a".repeat(200)))))
    }

    private fun View.labels(): List<TextView> = when (this) {
        is TextView -> listOf(this)
        is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).labels() }
        else -> emptyList()
    }

    @Test fun oldLinkAndSavedAddressRequireANewCode() {
        val old = address.replace("https:", "http:")
        val uri = Uri.parse(link(old).substringBefore("&cert="))
        assertNull(Computer.read(uri))
        val app = RuntimeEnvironment.getApplication()
        Look.prefs(app).edit().putBoolean("welcomed", true).commit()
        val prefs = app.getSharedPreferences("api", 0)
        prefs.edit().putString("base", old).putString("model", model).commit()
        val before = prefs.all
        Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_VIEW, uri)).setup()
        val labels = ShadowDialog.getLatestDialog()!!.window!!.decorView.labels()
        assertTrue(labels.any { it.text.toString() == Computer.outdated })
        assertFalse(labels.any { it.text.toString() == "Connect" })
        assertEquals(before, prefs.all)
        val error = assertThrows(IOException::class.java) { Api.models(Api.load(app)) }
        assertEquals(Computer.outdated, error.message)
    }

    /** Ollama and similar programs at home use plain http, added by hand. */
    @Test fun otherHomeServersAreNotOldComputers() {
        for (s in listOf("http://192.168.1.5:11434/v1", "http://10.0.0.2:1234/v1", "http://localhost:8080/v1", "https://192.168.1.5:8765/v1")) assertFalse(s, Computer.legacy(s))
        assertTrue(Computer.legacy("http://192.168.1.5:8765/v1"))
    }

    @Test fun editingTheComputerAddressClearsItsPin() {
        val app = RuntimeEnvironment.getApplication()
        Look.prefs(app).edit().putBoolean("welcomed", true).commit()
        Api.save(app, ApiConfig(address, model, "", 0.0, 0.0, 0.0, 0.0, cert))
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val row = Settings.page(main).labels().single { it.text.toString() == "API connection" }.parent as View
        row.performClick()
        val labels = main.window.decorView.labels()
        val other = "https://10.0.0.1:8765/v1"
        labels.single { it.contentDescription == "Address" }.text = other
        labels.single { it.text.toString() == "Save and use" }.performClick()
        assertEquals(other, Api.load(app).base)
        assertEquals("", Api.load(app).cert)
    }

    @Test fun backupLeavesOutKeyAndFingerprint() {
        val app = RuntimeEnvironment.getApplication()
        Api.save(app, ApiConfig(address, model, "", 0.0, 0.0, 0.0, 0.0, cert))
        assertEquals(cert, Api.load(app).cert)
        app.getSharedPreferences("api", 0).edit().putString("key", key).commit()
        val password = "test only".toCharArray()
        val bytes = ByteArrayOutputStream()
        Backup.write(app, password, bytes)
        val input = DataInputStream(bytes.toByteArray().inputStream())
        val frames = BackupFrames.open(input, password)
        while (true) {
            val frame = frames.read(input)
            if (frame.isEmpty()) break
            val text = frame.toString(Charsets.ISO_8859_1)
            assertFalse(text.contains(key))
            assertFalse(text.contains(cert))
        }
    }

    @Test fun pastedLinkGetsTheSameQuestion() {
        val app = RuntimeEnvironment.getApplication()
        Look.prefs(app).edit().putBoolean("welcomed", true).commit()
        val before = app.getSharedPreferences("api", 0).all
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        fun paste(link: String): List<String> {
            (Settings.page(main).labels().single { it.text.toString() == "Your computer" }.parent as View).performClick()
            main.window.decorView.labels().last { it.text.toString() == "Paste a link" }.performClick()
            val form = ShadowDialog.getLatestDialog()!!.window!!.decorView.labels()
            form.single { it is android.widget.EditText }.text = " $link\n"
            form.single { it.text.toString() == "Continue" }.performClick()
            val shown = ShadowDialog.getLatestDialog()!!
            return if (shown.isShowing) shown.window!!.decorView.labels().map { it.text.toString() } else emptyList()
        }
        val sheet = paste(link())
        for (s in listOf("Connect to this computer?", address, model, "Connect", "Not now")) assertTrue(s, s in sheet)
        ShadowDialog.getLatestDialog()!!.dismiss()
        for (bad in listOf(link("https://203.0.113.1:80/v1"), "https://example.org", "mailto:nobody", "phonent:connect", ""))
            assertTrue(bad, paste(bad).isEmpty())
        assertEquals(before, app.getSharedPreferences("api", 0).all)
    }

    @Test fun openingOnlyAsks() {
        val app = RuntimeEnvironment.getApplication()
        Look.prefs(app).edit().putBoolean("welcomed", true).commit()
        val prefs = app.getSharedPreferences("api", 0)
        prefs.edit().putString("model", "previous").commit()
        val before = prefs.all
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link()))
        val main = Robolectric.buildActivity(MainActivity::class.java, intent).setup().get()
        assertNull(main.intent.action)
        val sheet = ShadowDialog.getLatestDialog()!!
        assertTrue(sheet.isShowing)
        val labels = sheet.window!!.decorView.labels()
        for (s in listOf("Connect to this computer?", address, model, Computer.warning, "Connect")) assertTrue(labels.any { it.text.toString() == s })
        assertFalse(labels.any { it.text.contains(key) || it.text.contains(cert) })
        assertEquals(before, prefs.all)
        labels.single { it.text.toString() == "Not now" }.performClick()
        assertFalse(sheet.isShowing)
        assertEquals(before, prefs.all)
        assertFalse(Options.useApi(main))
    }
}
