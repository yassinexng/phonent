package local.phonent

import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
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
    private val address = "http://192.168.1.5:8765/v1"
    private val key = "ab_-".repeat(8)
    private val model = "Test / small:1"
    private fun link(base: String = address, token: String = key, name: String = model) =
        "phonent://connect?address=${Uri.encode(base)}&key=${Uri.encode(token)}&model=${Uri.encode(name)}"

    @Test fun goodLink() {
        for (ip in listOf("192.168.1.5", "10.0.0.1", "172.16.0.1", "172.31.255.254")) {
            val base = "http://$ip:8765/v1"
            val offer = Computer.read(Uri.parse(link(base)))!!
            assertEquals(base, offer.address)
            assertEquals(key, offer.key)
            assertEquals(model, offer.model)
        }
    }

    @Test fun onlyPrivateHttpWithPortAndExactPath() {
        for (base in listOf("https://10.0.0.1:80/v1", "http://user@10.0.0.1:80/v1", "http://10.0.0.1/v1",
            "http://172.32.0.1:80/v1", "http://203.0.113.1:80/v1", "http://10.0.0.256:80/v1",
            "http://10.0.0.1:65536/v1", "$address/", "$address?extra=1", "$address#fragment")) {
            assertNull(Computer.read(Uri.parse(link(base))))
        }
    }

    @Test fun exactLinkAndParameters() {
        val good = link()
        for (bad in listOf(good.replace("phonent:", "https:"), good.replace("connect", "user@connect"),
            good.replace("connect", "other"), good.replace("&key=$key", ""), "$good&extra=1",
            "$good&model=a", "$good&key=$key", "$good&address=${Uri.encode(address)}", "$good#fragment")) {
            assertNull(Computer.read(Uri.parse(bad)))
        }
    }

    @Test fun valueLimits() {
        for (token in listOf("a".repeat(15), "a".repeat(129), "$key+")) assertNull(Computer.read(Uri.parse(link(token = token))))
        for (name in listOf("", "a".repeat(201), "a\nb", "a\u202eb")) assertNull(Computer.read(Uri.parse(link(name = name))))
        assertNotNull(Computer.read(Uri.parse(link(token = "a".repeat(128), name = "a".repeat(200)))))
    }

    private fun View.labels(): List<TextView> = when (this) {
        is TextView -> listOf(this)
        is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).labels() }
        else -> emptyList()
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
        assertFalse(labels.any { it.text.contains(key) })
        assertEquals(before, prefs.all)
        labels.single { it.text.toString() == "Not now" }.performClick()
        assertFalse(sheet.isShowing)
        assertEquals(before, prefs.all)
        assertFalse(Options.useApi(main))
    }
}
