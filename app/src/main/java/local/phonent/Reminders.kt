package local.phonent

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.json.JSONArray
import org.json.JSONObject

/** Reminders that arrive as a notification at the right time, also after a restart. */
object Reminders {
    data class Item(val id: Int, val text: String, val at: Long)
    private fun file(c: Context) = File(c.filesDir, "reminders.json")

    @Synchronized fun all(c: Context): List<Item> = if (!file(c).exists()) emptyList() else JSONArray(file(c).readText()).let { a ->
        List(a.length()) { a.getJSONObject(it).run { Item(getInt("id"), getString("text"), getLong("at")) } }
    }.sortedBy { it.at }
    @Synchronized private fun save(c: Context, items: List<Item>) =
        file(c).writeText(JSONArray(items.map { JSONObject().put("id", it.id).put("text", it.text).put("at", it.at) }).toString())

    fun add(c: Context, text: String, at: Long): Item {
        require(at > System.currentTimeMillis()) { "That time has already passed" }
        val item = Item((System.currentTimeMillis() / 100 % Int.MAX_VALUE).toInt(), text.trim().replaceFirstChar { it.uppercase() }, at)
        save(c, all(c) + item)
        schedule(c, item)
        return item
    }
    fun cancel(c: Context, id: Int) {
        c.getSystemService(AlarmManager::class.java).cancel(intent(c, "ring", id))
        save(c, all(c).filterNot { it.id == id })
    }
    private fun schedule(c: Context, item: Item) =
        c.getSystemService(AlarmManager::class.java).setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.at, intent(c, "ring", item.id))
    fun restore(c: Context) = all(c).forEach { schedule(c, it) }

    private fun intent(c: Context, what: String, id: Int) = PendingIntent.getBroadcast(c, id,
        Intent(c, ReminderReceiver::class.java).setAction(what).putExtra("id", id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun ring(c: Context, id: Int) {
        val item = all(c).firstOrNull { it.id == id } ?: return
        val manager = c.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("reminders", "Reminders", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        manager.notify(id, Notification.Builder(c, "reminders").setSmallIcon(R.drawable.i_bell).setContentTitle(item.text).setContentText("You asked me to remind you")
            .setCategory(Notification.CATEGORY_REMINDER).setContentIntent(open).setAutoCancel(true).setDeleteIntent(intent(c, "done", id))
            .addAction(Notification.Action.Builder(null, "Done", intent(c, "done", id)).build())
            .addAction(Notification.Action.Builder(null, "In 10 minutes", intent(c, "later", id)).build()).build())
    }
    fun snooze(c: Context, id: Int) {
        val item = all(c).firstOrNull { it.id == id }?.copy(at = System.currentTimeMillis() + 600_000) ?: return
        save(c, all(c).filterNot { it.id == id } + item)
        schedule(c, item)
    }

    fun say(at: Long): String {
        val t = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
        val day = when (t.toLocalDate()) { LocalDate.now() -> "today"; LocalDate.now().plusDays(1) -> "tomorrow"; else -> t.format(DateTimeFormatter.ofPattern("EEE d MMM")) }
        return "$day at ${t.format(DateTimeFormatter.ofPattern("HH:mm"))}"
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val id = i.getIntExtra("id", 0)
        val shade = c.getSystemService(NotificationManager::class.java)
        when (i.action) {
            "ring" -> Reminders.ring(c, id)
            "later" -> { Reminders.snooze(c, id); shade.cancel(id) }
            "done" -> { Reminders.cancel(c, id); shade.cancel(id) }
            else -> Reminders.restore(c)
        }
    }
}
