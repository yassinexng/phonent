package local.phonent

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.json.JSONArray
import org.json.JSONObject

/** Reminders that arrive as a notification at the right time, also after a restart. */
object Reminders {
    const val BLOCKED = "Turn on notifications in the app's settings to receive reminders."
    const val UNAVAILABLE = "Allow alarms and reminders for Phonent in the phone's settings."
    fun warning(c: Context): String? = when {
        Build.VERSION.SDK_INT >= 33 -> null
        !c.getSystemService(NotificationManager::class.java).areNotificationsEnabled() -> BLOCKED
        Build.VERSION.SDK_INT >= 31 && !c.getSystemService(AlarmManager::class.java).canScheduleExactAlarms() -> UNAVAILABLE
        else -> null
    }

    data class Item(val id: Int, val text: String, val at: Long, val person: String = "", val number: String = "")
    private fun file(c: Context) = File(c.filesDir, "reminders.json")

    @Synchronized fun all(c: Context): List<Item> = if (!file(c).exists()) emptyList() else JSONArray(file(c).readText()).let { a ->
        List(a.length()) { a.getJSONObject(it).run { Item(getInt("id"), getString("text"), getLong("at"), optString("person"), optString("number")) } }
    }.sortedBy { it.at }
    @Synchronized private fun save(c: Context, items: List<Item>) =
        file(c).swap(JSONArray(items.map { JSONObject().put("id", it.id).put("text", it.text).put("at", it.at).put("person", it.person).put("number", it.number) }).toString())

    /** With a person, it is a WhatsApp message that waits for a yes when its time comes. */
    @Synchronized fun add(c: Context, text: String, at: Long, person: String = "", number: String = ""): Item {
        require(at > System.currentTimeMillis()) { "That time has already passed" }
        val taken = all(c).map { it.id }
        var id = (System.currentTimeMillis() / 100 % Int.MAX_VALUE).toInt()
        while (id in taken) id++
        val item = Item(id, if (person.isEmpty()) text.trim().replaceFirstChar { it.uppercase() } else text, at, person, number)
        // Without exact alarms it still rings, only later.
        warning(c)?.let { if (it != UNAVAILABLE) error(it) }
        store(c, item, all(c) + item)
        return item
    }
    @Synchronized fun cancel(c: Context, id: Int) {
        c.getSystemService(AlarmManager::class.java).cancel(intent(c, "ring", id))
        save(c, all(c).filterNot { it.id == id })
        approvals(c).edit().remove(id.toString()).remove("tap.$id").commit()
        rung(c).edit().remove(id.toString()).commit()
    }
    private fun store(c: Context, item: Item, items: List<Item>) {
        save(c, items)
        rung(c).edit().remove(item.id.toString()).commit()
        if (!schedule(c, item)) late(c)
    }
    /** False when Android 12 refuses exact alarms, so the reminder may come some minutes late. */
    private fun schedule(c: Context, item: Item): Boolean {
        val alarms = c.getSystemService(AlarmManager::class.java)
        val ring = intent(c, "ring", item.id)
        // On 12 access can also be revoked between checking and scheduling.
        if (Build.VERSION.SDK_INT < 31 || Build.VERSION.SDK_INT >= 33 || alarms.canScheduleExactAlarms()) try {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.at, ring)
            return true
        } catch (e: SecurityException) { if (Build.VERSION.SDK_INT !in 31..32) throw e }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.at, ring)
        return false
    }
    private fun late(c: Context) = c.mainExecutor.execute { android.widget.Toast.makeText(c, Words.say(UNAVAILABLE), android.widget.Toast.LENGTH_LONG).show() }
    fun restore(c: Context) { if (all(c).map { schedule(c, it) }.any { !it }) late(c) }

    /** Android 12 drops exact alarms without a word when their access is taken back, so they are set again when the app opens. */
    fun opened(c: Context) {
        if (Build.VERSION.SDK_INT !in 31..32) return
        val shown = rung(c)
        for (item in all(c)) if (item.at > System.currentTimeMillis() || !shown.contains(item.id.toString())) schedule(c, item)
    }
    /** Reminders that already came, so opening the app doesn't show them again. */
    private fun rung(c: Context) = c.getSharedPreferences("rung", 0)

    fun refreshPrivacy(c: Context) {
        val manager = c.getSystemService(NotificationManager::class.java)
        val items = all(c).associateBy { it.id }
        for (note in manager.activeNotifications) {
            val item = items[note.id]
            if (item != null) show(c, item) else if (Options.on(c, Options.appLock)) manager.cancel(note.id)
        }
    }

    private fun intent(c: Context, what: String, id: Int) = PendingIntent.getBroadcast(c, id,
        Intent(c, ReminderReceiver::class.java).setAction(what).putExtra("id", id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    // Approval with the phone's lock covers exactly this person, text and time. It never goes into a backup.
    private fun approvals(c: Context) = c.getSharedPreferences("approved", 0)
    private fun seal(i: Item) = java.security.MessageDigest.getInstance("SHA-256")
        .digest(JSONArray(listOf(i.id, i.at, i.person, i.number, i.text)).toString().toByteArray()).joinToString("") { "%02x".format(it) }
    fun approve(c: Context, item: Item) { approvals(c).edit().putString(item.id.toString(), seal(item)).commit() }
    fun approved(c: Context, item: Item) = item.person.isNotEmpty() && approvals(c).getString(item.id.toString(), null) == seal(item)
    /** An approval works once, and only on time. */
    internal fun useApproval(c: Context, item: Item, now: Long = System.currentTimeMillis()): Boolean {
        val good = approved(c, item) && now - item.at in -60_000..300_000
        approvals(c).edit().remove(item.id.toString()).commit()
        return good
    }

    fun ring(c: Context, id: Int) {
        val item = all(c).firstOrNull { it.id == id } ?: return
        rung(c).edit().putBoolean(id.toString(), true).commit()
        if (item.person.isEmpty() || !useApproval(c, item)) return show(c, item)
        val going = Sender.alone(People.Person(item.person, item.number), item.text) { sent ->
            // The log writes to a file, so it leaves the main thread.
            kotlin.concurrent.thread { ActionLog(c).track("send_whatsapp", ActionLog.Source.AUTOMATION) { if (sent) "Sent" else "Failed" } }
            if (sent) { cancel(c, id); told(c, item) } else show(c, item)
        }
        if (!going) show(c, item)
    }

    // MainActivity is exported. Only the immutable notification intent gets this ticket.
    private fun review(c: Context, action: String, id: Int): PendingIntent {
        val ticket = java.util.UUID.randomUUID().toString()
        approvals(c).edit().putString("tap.$id", ticket).apply()
        val open = Intent(c, MainActivity::class.java).setAction(action).putExtra("id", id).putExtra("ticket", ticket)
        return PendingIntent.getActivity(c, id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    internal fun fromNotification(c: Context, i: Intent): Boolean {
        val ticket = i.getStringExtra("ticket") ?: return false
        return ticket == approvals(c).getString("tap.${i.getIntExtra("id", 0)}", null)
    }

    private fun notification(c: Context) = Notification.Builder(c, "reminders").setVisibility(Notification.VISIBILITY_SECRET)

    private fun told(c: Context, item: Item) {
        val manager = c.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("reminders", "Reminders", NotificationManager.IMPORTANCE_HIGH))
        val note = notification(c).setSmallIcon(R.drawable.i_chat).setContentTitle("Phonent").setAutoCancel(true)
        if (!Options.on(c, Options.appLock)) note.setContentTitle("Sent to ${item.person} on WhatsApp").setContentText(item.text)
        manager.notify(item.id, note.build())
    }

    private fun show(c: Context, item: Item) {
        val id = item.id
        val manager = c.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("reminders", "Reminders", NotificationManager.IMPORTANCE_HIGH))
        val open = review(c, if (item.person.isEmpty()) "seen" else "send", id)
        if (Options.on(c, Options.appLock)) {
            val note = notification(c).setSmallIcon(R.drawable.i_bell).setContentTitle("Phonent").setContentIntent(open).setAutoCancel(true)
            return manager.notify(id, note.build())
        }
        if (item.person.isNotEmpty()) {
            return manager.notify(id, notification(c).setSmallIcon(R.drawable.i_chat).setContentTitle("Send to ${item.person} on WhatsApp?").setContentText(item.text)
                .setStyle(Notification.BigTextStyle().bigText(item.text)).setContentIntent(open).setAutoCancel(true)
                .addAction(Notification.Action.Builder(null, "Review and send", open).build())
                .setDeleteIntent(intent(c, "dismiss", id))
                .addAction(Notification.Action.Builder(null, "Don't send", intent(c, "decline", id)).build()).build())
        }
        manager.notify(id, notification(c).setSmallIcon(R.drawable.i_bell).setContentTitle(item.text).setContentText("You asked me to remind you")
            .setCategory(Notification.CATEGORY_REMINDER).setContentIntent(open).setAutoCancel(true).setDeleteIntent(intent(c, "done", id))
            .addAction(Notification.Action.Builder(null, "Done", intent(c, "done", id)).build())
            .addAction(Notification.Action.Builder(null, "In 10 minutes", intent(c, "later", id)).build()).build())
    }
    @Synchronized fun snooze(c: Context, id: Int) {
        val item = all(c).firstOrNull { it.id == id }?.copy(at = System.currentTimeMillis() + 600_000) ?: return
        store(c, item, all(c).filterNot { it.id == id } + item)
    }

    /** Such as "today at 18:00", in the app's language, because it goes into translated sentences. */
    fun say(at: Long): String {
        val t = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
        val lang = Words.language.takeIf { it in Words.codes && it.isNotEmpty() } ?: "en"
        val (today, tomorrow, clock) = when (lang) {
            "fr" -> Triple("aujourd’hui", "demain", "à")
            "ar" -> Triple("اليوم", "غدًا", "الساعة")
            "es" -> Triple("hoy", "mañana", "a las")
            else -> Triple("today", "tomorrow", "at")
        }
        val day = when (t.toLocalDate()) {
            LocalDate.now() -> today
            LocalDate.now().plusDays(1) -> tomorrow
            else -> t.format(DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.forLanguageTag(lang)))
        }
        return "$day $clock ${t.format(DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.ROOT))}"
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val id = i.getIntExtra("id", 0)
        val shade = c.getSystemService(NotificationManager::class.java)
        when (i.action) {
            "ring" -> Reminders.ring(c, id)
            "later" -> { Reminders.snooze(c, id); shade.cancel(id) }
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED" -> if (Build.VERSION.SDK_INT in 31..32) Reminders.restore(c)
            "done" -> { Reminders.cancel(c, id); shade.cancel(id) }
            "decline", "dismiss" -> {
                if (i.action == "decline") { Reminders.cancel(c, id); shade.cancel(id) }
                Words.load(c)
                android.widget.Toast.makeText(c, Words.say(Brain.NOT_SENT), android.widget.Toast.LENGTH_LONG).show()
            }
            else -> Reminders.restore(c)
        }
    }
}
