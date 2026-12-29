package local.phonent

import android.app.Notification
import android.app.NotificationManager
import android.content.ClipDescription
import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import java.io.File
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PrivacyTest {
    private val c get() = RuntimeEnvironment.getApplication()
    private val secure = WindowManager.LayoutParams.FLAG_SECURE
    private fun main() = Robolectric.buildActivity(MainActivity::class.java).setup().get()
    private fun View.labels(): List<TextView> = when (this) {
        is TextView -> listOf(this)
        is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).labels() }
        else -> emptyList()
    }
    private fun View.tap(label: String) {
        var target: View = labels().single { it.text.toString() == Words.say(label) }
        while (!target.isClickable) target = target.parent as View
        assertTrue(target.performClick())
    }

    @Test fun lockIsOptionalAndCoversReturningContentAndSheets() {
        assertFalse(Options.on(c, Options.appLock))
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup()
        val m = activity.get()
        val dialog = m.ui.sheet("Backup")
        for (window in listOf(m.window, dialog.window!!)) assertEquals(0, window.attributes.flags and secure)
        Options.flip(c, Options.appLock)
        activity.pause().stop()
        assertEquals(secure, m.window.attributes.flags and secure)
        assertEquals(secure, m.ui.sheet("Backup").window!!.attributes.flags and secure)
        assertEquals(View.INVISIBLE, m.requireViewById<View>(android.R.id.content).visibility)
        assertFalse(dialog.window!!.decorView.isShown)
        val fresh = Robolectric.buildActivity(MainActivity::class.java).create().get()
        assertEquals(View.INVISIBLE, fresh.requireViewById<View>(android.R.id.content).visibility)
    }

    @Test fun namesWithAnUnderscoreWork() {
        assertEquals("my_pc.local", Api.serverUrl("http://my_pc.local:1234/v1").host)
        for (bad in listOf("http://my_pc.example/v1", "http://a" + "@my_pc.local/v1", "http://my_pc.local:99999/v1"))
            assertThrows(bad, Exception::class.java) { Api.serverUrl(bad) }
    }

    @Test fun deleteNeedsConfirmation() {
        val m = main()
        val file = Shared.fresh(c, "test").apply { writeText("keep") }
        Settings.page(m).tap("Delete everything")
        val dialog = ShadowDialog.getLatestDialog()
        assertTrue(dialog.isShowing)
        dialog.window!!.decorView.tap("Keep it")
        assertFalse(dialog.isShowing)
        assertEquals("keep", file.readText())
    }

    @Test fun privacyFollowsAndChangesActualSettings() {
        val m = main()
        Api.save(c, ApiConfig("https://localhost/v1", "test", "", 0.0, 0.0, 0.0, 0.0))
        Options.useApi(c, true)
        Mcp.save(c, listOf(Mcp.Server("test", "https://localhost", "", true)))
        fun current() = Settings.privacy(m).labels().map { it.text.toString() }
        assertEquals(2, current().count { it == Words.say("On") })
        Settings.privacy(m).tap("API connection")
        ShadowDialog.getLatestDialog().window!!.decorView.tap("Turn off")
        assertFalse(Options.useApi(c))
        assertEquals(1, current().count { it == Words.say("On") })
        Settings.privacy(m).tap("Web search")
        ShadowDialog.getLatestDialog().window!!.decorView.tap("Off")
        assertEquals(Web.Mode.OFF, Web.mode(c))
        assertEquals(3, current().count { it == Words.say("Off") })
    }

    @Test fun screenshotsAreOffOnlyWhileASecretIsShown() {
        val m = main()
        val field = android.widget.EditText(m)
        m.hideFromScreenshots(field)
        val page = m.requireViewById<ViewGroup>(android.R.id.content)
        assertEquals(0, m.window.attributes.flags and secure)
        page.addView(field)
        assertEquals(secure, m.window.attributes.flags and secure)
        page.removeView(field)
        assertEquals(0, m.window.attributes.flags and secure)
    }

    @Test fun remoteModelAsksBeforeItGetsAPhotoAndOutsideTextMakesActionsAsk() {
        val source = Access.Source(Access.Origin.MODEL, remote = true)
        Access.set(c, "look_at_latest", Access.Mode.ALLOW)
        assertTrue(Access.check(c, "look_at_latest", source) is Verdict.Ask)
        Access.set(c, "set_alarm", Access.Mode.ALLOW)
        assertTrue(Access.check(c, "set_alarm", source) is Verdict.Run)
        source.read(Unit)
        assertTrue(Access.check(c, "set_alarm", source) is Verdict.Ask)
        Access.set(c, "set_alarm", Access.Mode.OFF)
        assertTrue(Access.check(c, "set_alarm", source) is Verdict.Blocked)
    }

    @Test fun noBorrowedFileAccessAndOnlyTemporaryCopiesExpire() {
        val kept = Shared.fresh(c, "test").apply { writeText("keep") }
        assertFalse(Shared.granted(c, Shared.uri(c, kept.name)))
        assertFalse(Shared.granted(c, Uri.fromFile(kept)))
        // Robolectric allows every address, so answer as Android would.
        var answer = android.content.pm.PackageManager.PERMISSION_DENIED
        val asked = mutableListOf<Int>()
        val phone = object : android.content.ContextWrapper(c) {
            override fun checkUriPermission(uri: Uri, pid: Int, uid: Int, flags: Int): Int { asked.add(flags); return answer }
        }
        val contacts = android.provider.ContactsContract.Contacts.CONTENT_URI
        assertFalse(Shared.granted(phone, contacts))
        answer = android.content.pm.PackageManager.PERMISSION_GRANTED
        assertTrue(Shared.granted(phone, contacts))
        assertTrue(Shared.granted(phone, contacts, write = true))
        val read = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
        assertEquals(listOf(read, read, android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION), asked)
        assertThrows(IOException::class.java) { Shared.file(c, "../test") }
        val old = Shared.temporary(c, "test")
        val fresh = Shared.temporary(c, "test")
        for (file in listOf(kept, old)) assertTrue(file.setLastModified(1L))
        Shared.clean(c)
        assertTrue(kept.exists() && fresh.exists())
        assertFalse(old.exists())
        Shared.discard(c, Shared.uri(c, fresh.name))
        assertFalse(fresh.exists())
    }

    @Test fun notificationsAndClipboardStayPrivate() {
        assertTrue(sensitiveClip("test").description.extras!!.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))
        File(c.filesDir, "reminders.json").writeText("""[{"id":12,"at":1,"text":"test"}]""")
        Reminders.ring(c, 12)
        val manager = c.getSystemService(NotificationManager::class.java)
        val note = manager.activeNotifications.single().notification
        assertEquals(Notification.VISIBILITY_SECRET, note.visibility)
        val tap = shadowOf(note.contentIntent).savedIntent
        assertTrue(Reminders.fromNotification(c, tap))
        val fake = Intent("seen").putExtra("id", 12)
        assertFalse(Reminders.fromNotification(c, fake))
        Look.prefs(c).edit().putBoolean("welcomed", true).commit()
        Robolectric.buildActivity(MainActivity::class.java, fake).setup()
        assertEquals(12, Reminders.all(c).single().id)
        Options.flip(c, Options.appLock)
        Reminders.refreshPrivacy(c)
        assertEquals("Phonent", manager.activeNotifications.single().notification.extras.getString(Notification.EXTRA_TITLE))
    }

    @Test fun serverAddressesAndRedirectTargetsCannotCarryCredentials() {
        for (address in listOf("http://example.invalid", "https://token@localhost", "https://localhost/?key=test", "http://localhost\\@example.invalid", "file:///test")) {
            val failure = assertThrows(IOException::class.java) { Api.serverUrl(address) }
            assertFalse(failure.message.orEmpty().contains("token"))
        }
        assertEquals("http", Api.serverUrl("http://localhost/v1").protocol)
        // Some MCP servers have a query in their address.
        assertEquals("a=1", Api.serverUrl("https://localhost/mcp?a=1", query = true).query)
    }

    @Suppress("DEPRECATION")
    @Test fun miniAppsCannotReadFilesOrOpenExternalApps() {
        val web = MiniApps.web(c, "test", "<p>test</p>") {}
        assertTrue(web.settings.blockNetworkLoads)
        assertFalse(web.settings.allowContentAccess || web.settings.allowFileAccess)
        assertFalse(web.settings.allowUniversalAccessFromFileURLs || web.settings.allowFileAccessFromFileURLs)
        assertTrue(web.webViewClient.shouldOverrideUrlLoading(web, "phonent://connect"))
        web.destroy()
    }
}
