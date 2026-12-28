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

    fun email(c: Context, name: String): String? = c.contentResolver.query(android.provider.ContactsContract.CommonDataKinds.Email.CONTENT_URI, arrayOf("display_name", "data1"), null, null, null)?.use { q ->
        buildList { while (q.moveToNext()) if (plain(name) in plain(q.getString(0) ?: "")) add(q.getString(1)) }.distinct().singleOrNull()
    }

    /** Exact name first, otherwise everyone whose name holds all the words. */
    fun find(c: Context, name: String): List<Person> {
        val words = plain(name).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val all = c.contentResolver.query(Phone.CONTENT_URI, arrayOf(Phone.DISPLAY_NAME, Phone.NORMALIZED_NUMBER, Phone.NUMBER), null, null, null)?.use {
            buildList { while (it.moveToNext()) add(Person(it.getString(0) ?: "", it.getString(1) ?: it.getString(2) ?: "")) }
        }.orEmpty().filter { it.number.isNotBlank() }.distinctBy { it.name to it.number.filter(Char::isDigit) }
        return all.filter { plain(it.name).split(Regex("[^\\p{L}\\p{N}]+")).filter(String::isNotEmpty) == words }.ifEmpty { all.filter { p -> plain(p.name).let { n -> words.all { it in n } } } }
            .ifEmpty { all.filter { p -> plain(p.name).split(' ').let { n -> words.all { w -> n.any { near(w, it) } } } } }
            // Then the closest: every name begins with the same three letters.
            .ifEmpty { all.filter { p -> plain(p.name).split(' ').let { n -> words.all { w -> w.length > 2 && n.any { it.startsWith(w.take(3)) } } } } }
    }

    /** Forgives a slip in the spelling: one letter in a short word, two in a long one. */
    private fun near(a: String, b: String): Boolean {
        val most = if (a.length > 6) 2 else if (a.length > 3) 1 else 0
        if (kotlin.math.abs(a.length - b.length) > most) return false
        var row = IntArray(b.length + 1) { it }
        for (i in a.indices) {
            val next = IntArray(b.length + 1); next[0] = i + 1
            for (j in b.indices) next[j + 1] = minOf(next[j] + 1, row[j + 1] + 1, row[j] + if (a[i] == b[j]) 0 else 1)
            row = next
        }
        return row[b.length] <= most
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
        // Only in the chat of the person who was approved.
        val title = root.findAccessibilityNodeInfosByViewId("$app:id/conversation_contact_name").firstOrNull()?.text?.toString()?.trim() ?: return
        val digits = title.filter(Char::isDigit)
        if (title != job.name.trim() && (digits.length < 8 || digits != job.name.filter(Char::isDigit))) return
        val box = root.findAccessibilityNodeInfosByViewId("$app:id/entry").firstOrNull() ?: return
        if (box.text?.toString()?.trim() != job.text.trim()) return
        val button = root.findAccessibilityNodeInfosByViewId("$app:id/send").firstOrNull() ?: return
        waiting = null
        val sent = button.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        job.done(sent)
        if (sent) startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    private fun finish(job: Job, sent: Boolean) { waiting = null; job.done(sent) }

    class Job(val name: String, val text: String, val until: Long, val done: (Boolean) -> Unit)

    companion object {
        val APPS = listOf("com.whatsapp", "com.whatsapp.w4b")
        @Volatile var ready = false; private set
        @Volatile private var waiting: Job? = null

        fun app(c: Context) = APPS.firstOrNull { c.packageManager.getLaunchIntentForPackage(it) != null }
        fun chat(app: String, person: People.Person, text: String): Intent =
            Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/${person.number.filter(Char::isDigit)}?text=${Uri.encode(text)}")).setPackage(app)
        fun expect(name: String, text: String, done: (Boolean) -> Unit) { waiting = Job(name, text, System.currentTimeMillis() + 15_000, done) }
        fun forget() { waiting = null }
        fun settings() = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
    }
}
