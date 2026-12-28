package local.phonent

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.text.Normalizer

/** Finds people in the contacts by name. */
object People {
    data class Person(val name: String, val number: String)
    private fun plain(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")

    /** Exact name first, otherwise everyone whose name holds all the words. */
    fun find(c: Context, name: String): List<Person> {
        val words = plain(name).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val all = c.contentResolver.query(Phone.CONTENT_URI, arrayOf(Phone.DISPLAY_NAME, Phone.NORMALIZED_NUMBER, Phone.NUMBER), null, null, null)?.use {
            buildList { while (it.moveToNext()) add(Person(it.getString(0) ?: "", it.getString(1) ?: it.getString(2) ?: "")) }
        }.orEmpty().filter { it.number.isNotBlank() }.distinctBy { it.name to it.number.filter(Char::isDigit) }
        return all.filter { plain(it.name).trim() == words.joinToString(" ") }.ifEmpty { all.filter { p -> plain(p.name).let { n -> words.all { it in n } } } }
    }
}

/**
 * Presses Send in WhatsApp for a message the person has just approved in Phonent.
 * It only sees WhatsApp, does nothing unless a message is waiting, and works once per approval.
 */
class Sender : AccessibilityService() {
    override fun onServiceConnected() { ready = true }
    override fun onUnbind(i: Intent?): Boolean { ready = false; return super.onUnbind(i) }
    override fun onInterrupt() {}

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        val job = waiting ?: return
        if (System.currentTimeMillis() > job.until) return finish(job, false)
        val root = rootInActiveWindow ?: return
        val app = root.packageName?.toString() ?: return
        if (app !in APPS) return
        val box = root.findAccessibilityNodeInfosByViewId("$app:id/entry").firstOrNull() ?: return
        if (box.text?.toString()?.trim() != job.text.trim()) return
        val button = root.findAccessibilityNodeInfosByViewId("$app:id/send").firstOrNull() ?: return
        waiting = null
        val sent = button.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        job.done(sent)
        if (sent) startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    private fun finish(job: Job, sent: Boolean) { waiting = null; job.done(sent) }

    class Job(val text: String, val until: Long, val done: (Boolean) -> Unit)

    companion object {
        val APPS = listOf("com.whatsapp", "com.whatsapp.w4b")
        @Volatile var ready = false; private set
        @Volatile private var waiting: Job? = null

        fun app(c: Context) = APPS.firstOrNull { c.packageManager.getLaunchIntentForPackage(it) != null }
        fun chat(app: String, person: People.Person, text: String): Intent =
            Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/${person.number.filter(Char::isDigit)}?text=${Uri.encode(text)}")).setPackage(app)
        fun expect(text: String, done: (Boolean) -> Unit) { waiting = Job(text, System.currentTimeMillis() + 15_000, done) }
        fun forget() { waiting = null }
        fun settings() = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
    }
}
