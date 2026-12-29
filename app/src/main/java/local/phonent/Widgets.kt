package local.phonent

import android.app.ActivityManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.RemoteViews
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** The task lists behind the pad widget, kept in one small file. */
object Tasks {
    val lists = listOf("Today", "Projects", "Révisions")
    data class Task(val list: String, val text: String, val done: Boolean)
    private fun file(c: Context) = File(c.filesDir, "tasks.json")
    private fun prefs(c: Context) = c.getSharedPreferences("tasks", 0)

    @Synchronized fun all(c: Context): List<Task> = if (!file(c).exists()) emptyList() else JSONArray(file(c).readText()).let { a ->
        List(a.length()) { a.getJSONObject(it).run { Task(getString("list"), getString("text"), getBoolean("done")) } }
    }
    @Synchronized private fun save(c: Context, tasks: List<Task>) {
        file(c).writeText(JSONArray(tasks.map { JSONObject().put("list", it.list).put("text", it.text).put("done", it.done) }).toString())
        TasksWidget.refresh(c)
    }
    fun current(c: Context) = prefs(c).getInt("tab", 0).coerceIn(lists.indices)
    fun choose(c: Context, tab: Int) { prefs(c).edit().putInt("tab", tab).commit(); TasksWidget.refresh(c) }
    fun match(name: String): String {
        val key = Instant.fold(name.trim())
        return lists.firstOrNull { Instant.fold(it) == key } ?: lists.first()
    }
    fun add(c: Context, list: String, text: String) = save(c, all(c) + Task(list, text.trim(), false))
    @Synchronized fun set(c: Context, task: Task, done: Boolean) {
        val tasks = all(c).toMutableList()
        val i = tasks.indexOf(task.copy(done = !done))
        if (i < 0) return
        tasks[i] = tasks[i].copy(done = done)
        save(c, tasks)
    }
    fun clearDone(c: Context) = save(c, all(c).filterNot { it.done })
}

/** Colours a widget for the dark or light vibe. */
private fun RemoteViews.dress(c: Context, card: Boolean, main: List<Int>, soft: List<Int> = emptyList(), accent: List<Int> = emptyList()) {
    if (card) setInt(R.id.root, "setBackgroundResource", if (Vibe.light(c)) R.drawable.bg_card_light else R.drawable.bg_card)
    main.forEach { setTextColor(it, Vibe.text(c)) }
    soft.forEach { setTextColor(it, Vibe.soft(c)) }
    accent.forEach { setTextColor(it, Vibe.accent(c)) }
}
private fun Context.push(widget: Class<*>, build: () -> RemoteViews) {
    val manager = AppWidgetManager.getInstance(this)
    val ids = manager.getAppWidgetIds(ComponentName(this, widget))
    if (ids.isNotEmpty()) manager.updateAppWidget(ids, build())
}
private fun Context.screen(target: Class<*>, code: Int) =
    PendingIntent.getActivity(this, code, Intent(this, target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
private fun Context.tap(what: String, tab: Int = 0) = PendingIntent.getBroadcast(
    this, 0, Intent(this, WidgetTap::class.java).setAction("$what:$tab"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

private class Stats(c: Context) {
    private val battery = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0
    val temp = (battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10
    val charging = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
    private val memory = ActivityManager.MemoryInfo().also { c.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
    val ram = (100 - memory.availMem * 100 / memory.totalMem).toInt()
    private val disk = StatFs(Environment.getDataDirectory().path)
    val used = (100 - disk.availableBytes * 100 / disk.totalBytes).toInt()
    val free = "%.1f GB free".format(disk.availableBytes / 1e9)
    val uptime = (SystemClock.elapsedRealtime() / 60000).let { if (it >= 1440) "${it / 1440}d, ${it / 60 % 24}h" else "${it / 60}h, ${it % 60}m" }
}

class ClockWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = refresh(c)
    companion object {
        fun refresh(c: Context) = c.push(ClockWidget::class.java) {
            val s = Stats(c)
            RemoteViews(c.packageName, R.layout.w_clock).apply {
                dress(c, true, listOf(R.id.date, R.id.time, R.id.suffix, R.id.pill1, R.id.pill2))
                for (pill in listOf(R.id.pill1, R.id.pill2)) setInt(pill, "setBackgroundResource", if (Vibe.light(c)) R.drawable.bg_card_light else R.drawable.bg_pill)
                setTextViewText(R.id.pill1, "${s.level}%" + (if (s.charging) " · Charging" else " · ${s.temp}°C"))
                setTextViewText(R.id.pill2, "${s.uptime}  ·  Android ${Build.VERSION.RELEASE}")
                val clock = Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS)
                setOnClickPendingIntent(R.id.root, PendingIntent.getActivity(c, 9, clock, PendingIntent.FLAG_IMMUTABLE))
            }
        }
    }
}

class SystemWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = refresh(c)
    companion object {
        fun refresh(c: Context) = c.push(SystemWidget::class.java) {
            val s = Stats(c)
            RemoteViews(c.packageName, R.layout.w_system).apply {
                dress(c, true, listOf(R.id.bat, R.id.ram, R.id.disk, R.id.temp), listOf(R.id.free))
                if (Build.VERSION.SDK_INT >= 31) setColorStateList(R.id.bar, "setProgressTintList", ColorStateList.valueOf(Vibe.accent(c)))
                setTextViewText(R.id.bat, "${s.level}%")
                setTextViewText(R.id.ram, "${s.ram}%")
                setTextViewText(R.id.disk, "${s.used}%")
                setTextViewText(R.id.temp, "${s.temp}°C")
                setProgressBar(R.id.bar, 100, s.used, false)
                setTextViewText(R.id.free, "Storage  ·  ${s.free}")
                setOnClickPendingIntent(R.id.root, c.tap("stats"))
            }
        }
    }
}

class TasksWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = refresh(c)
    companion object {
        fun refresh(c: Context) = c.push(TasksWidget::class.java) {
            val tab = Tasks.current(c)
            val tasks = if (Options.on(c, Options.appLock)) emptyList() else Tasks.all(c).filter { it.list == Tasks.lists[tab] }.sortedBy { it.done }
            RemoteViews(c.packageName, R.layout.w_tasks).apply {
                dress(c, true, emptyList(), listOf(R.id.add, R.id.empty), listOf(R.id.ask))
                listOf(R.id.tab0, R.id.tab1, R.id.tab2).forEachIndexed { i, id ->
                    setTextViewText(id, Tasks.lists[i])
                    setInt(id, "setBackgroundResource", if (i != tab) 0 else if (Vibe.light(c)) R.drawable.bg_tab_light else R.drawable.bg_tab)
                    setTextColor(id, if (i == tab) Vibe.onAccent(c) else Vibe.text(c))
                    setOnClickPendingIntent(id, c.tap("tab", i))
                }
                setOnClickPendingIntent(R.id.add, c.screen(AddTaskActivity::class.java, 2))
                setOnClickPendingIntent(R.id.ask, c.screen(MainActivity::class.java, 3))
                if (Build.VERSION.SDK_INT < 31) {
                    setViewVisibility(R.id.list, View.GONE)
                    if (tasks.isNotEmpty()) setTextViewText(R.id.empty, tasks.take(4).joinToString("\n") { (if (it.done) "✓ " else "○ ") + it.text })
                    setOnClickPendingIntent(R.id.empty, c.screen(AddTaskActivity::class.java, 2))
                    return@apply
                }
                val items = RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(false).setViewTypeCount(1)
                tasks.forEachIndexed { i, t ->
                    items.addItem(i.toLong(), RemoteViews(c.packageName, R.layout.w_task).apply {
                        setTextViewText(R.id.title, t.text)
                        setImageViewResource(R.id.check, if (t.done) R.drawable.ic_done else R.drawable.ic_open)
                        setInt(R.id.title, "setPaintFlags", Paint.ANTI_ALIAS_FLAG or if (t.done) Paint.STRIKE_THRU_TEXT_FLAG else 0)
                        setTextColor(R.id.title, if (t.done) Vibe.soft(c) else Vibe.text(c))
                        setOnClickFillInIntent(R.id.row, Intent().putExtra("list", t.list).putExtra("text", t.text).putExtra("done", !t.done))
                    })
                }
                setRemoteAdapter(R.id.list, items.build())
                setViewVisibility(R.id.empty, if (tasks.isEmpty()) View.VISIBLE else View.GONE)
                setPendingIntentTemplate(R.id.list, PendingIntent.getBroadcast(c, 1, Intent(c, WidgetTap::class.java).setAction("task:0"),
                    PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            }
        }
    }
}

class MusicWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = refresh(c)
    companion object {
        private var lastArt: Bitmap? = null
        private var cover: Bitmap? = null
        private var tint = 0
        private var lastAccent = 0

        fun refresh(c: Context) = c.push(MusicWidget::class.java) {
            val player = PlayerService.player
            val info = player?.metadata
            val art = info?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: info?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            val accent = Vibe.accent(c)
            if (art !== lastArt || art == null || accent != lastAccent) {
                lastAccent = accent
                lastArt = art
                cover = art?.let { Bitmap.createScaledBitmap(it, 240, 240, true) }
                tint = cover?.takeUnless { Vibe.light(c) }?.let { lean(accent, it) } ?: accent
            }
            RemoteViews(c.packageName, R.layout.w_music).apply {
                val allowed = c.getSystemService(android.app.NotificationManager::class.java).isNotificationListenerAccessGranted(android.content.ComponentName(c, PlayerService::class.java))
                dress(c, true, listOf(R.id.track), listOf(R.id.album))
                if (!allowed) setOnClickPendingIntent(R.id.root, PendingIntent.getActivity(c, 10, Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS), PendingIntent.FLAG_IMMUTABLE))
                else setOnClickPendingIntent(R.id.root, c.tap("none"))
                for (b in listOf(R.id.prev, R.id.next)) setInt(b, "setColorFilter", Vibe.text(c))
                setTextViewText(R.id.track, info?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: if (allowed) "Nothing playing" else "Allow music access")
                setTextViewText(R.id.artist, info?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: if (allowed) "Play something to see it here" else "Tap here, then turn on Phonent")
                setTextViewText(R.id.album, info?.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: "")
                if (cover != null) setImageViewBitmap(R.id.cover, cover) else setImageViewResource(R.id.cover, R.drawable.ic_note)
                setTextColor(R.id.artist, tint)
                val state = player?.playbackState
                val playing = state?.state == PlaybackState.STATE_PLAYING
                val length = info?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0
                val at = state?.run {
                    if (playing && position >= 0 && lastPositionUpdateTime > 0) position + ((SystemClock.elapsedRealtime() - lastPositionUpdateTime) * playbackSpeed.toDouble()).toLong() else position
                } ?: 0L
                setProgressBar(R.id.bar, 1000, if (length > 0) (at * 1000 / length).toInt().coerceIn(0, 1000) else 0, false)
                if (Build.VERSION.SDK_INT >= 31) setColorStateList(R.id.bar, "setProgressTintList", ColorStateList.valueOf(tint))
                setImageViewResource(R.id.play, if (playing) R.drawable.ic_pause else R.drawable.ic_play)
                setInt(R.id.play, "setColorFilter", tint)
                for ((id, what) in listOf(R.id.prev to "prev", R.id.play to "play", R.id.next to "next")) setOnClickPendingIntent(id, c.tap(what))
                player?.sessionActivity?.let { setOnClickPendingIntent(R.id.cover, it) }
            }
        }

        /** Moves the accent a little towards the cover's main colour, as the desktop does. */
        private fun lean(accent: Int, art: Bitmap): Int {
            if (art.config == Bitmap.Config.HARDWARE) return accent
            val small = Bitmap.createScaledBitmap(art, 12, 12, true)
            val hsv = FloatArray(3)
            var x = 0.0; var y = 0.0; var weight = 0.0
            for (i in 0 until 144) {
                Color.colorToHSV(small.getPixel(i % 12, i / 12), hsv)
                val w = (hsv[1] * hsv[2]).toDouble()
                x += w * Math.cos(Math.toRadians(hsv[0].toDouble())); y += w * Math.sin(Math.toRadians(hsv[0].toDouble())); weight += w
            }
            if (weight < 8) return accent
            val target = Color.HSVToColor(floatArrayOf(((Math.toDegrees(Math.atan2(y, x)) + 360) % 360).toFloat(), 0.32f, 0.93f))
            fun mix(a: Int, b: Int) = (a * 0.5 + b * 0.5).toInt()
            return Color.rgb(mix(Color.red(accent), Color.red(target)), mix(Color.green(accent), Color.green(target)), mix(Color.blue(accent), Color.blue(target)))
        }
    }
}

class WidgetTap : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val (what, tab) = (i.action ?: return).split(":")
        if (what in listOf("task", "tab") && Options.on(c, Options.appLock)) return
        val controls = PlayerService.player?.transportControls
        when (what) {
            "tab" -> Tasks.choose(c, tab.toInt())
            "task" -> Tasks.set(c, Tasks.Task(i.getStringExtra("list") ?: return, i.getStringExtra("text") ?: return, false), i.getBooleanExtra("done", true))
            "stats" -> { SystemWidget.refresh(c); ClockWidget.refresh(c) }
            "prev" -> controls?.skipToPrevious()
            "next" -> controls?.skipToNext()
            "play" -> if (PlayerService.player?.playbackState?.state == PlaybackState.STATE_PLAYING) controls?.pause() else controls?.play()
        }
    }
}

/** Follows the current media player. Android only allows this through notification access. */
class PlayerService : NotificationListenerService() {
    private val main = Handler(Looper.getMainLooper())
    private val sessions by lazy { getSystemService(MediaSessionManager::class.java) }
    private val changed = MediaSessionManager.OnActiveSessionsChangedListener { follow(it.orEmpty()) }
    private val tick = Runnable { draw() }
    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(m: MediaMetadata?) = draw()
        override fun onPlaybackStateChanged(s: PlaybackState?) = draw()
        override fun onSessionDestroyed() = follow(sessions.getActiveSessions(me()))
    }
    private val awake = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { SystemWidget.refresh(c); ClockWidget.refresh(c); draw() }
    }
    private fun me() = ComponentName(this, PlayerService::class.java)

    override fun onListenerConnected() {
        sessions.addOnActiveSessionsChangedListener(changed, me(), main)
        registerReceiver(awake, IntentFilter(Intent.ACTION_SCREEN_ON))
        follow(sessions.getActiveSessions(me()))
    }
    override fun onListenerDisconnected() {
        main.removeCallbacks(tick)
        sessions.removeOnActiveSessionsChangedListener(changed)
        runCatching { unregisterReceiver(awake) }
        player?.unregisterCallback(callback)
        player = null
    }
    private fun follow(all: List<MediaController>) {
        player?.unregisterCallback(callback)
        player = all.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: all.firstOrNull()
        player?.registerCallback(callback, main)
        draw()
    }
    private fun draw() {
        main.removeCallbacks(tick)
        MusicWidget.refresh(this)
        // Move the progress bar only while someone can see it.
        if (player?.playbackState?.state == PlaybackState.STATE_PLAYING && getSystemService(PowerManager::class.java).isInteractive) main.postDelayed(tick, 15_000)
    }
    companion object { @Volatile var player: MediaController? = null; private set }
}

class AddTaskActivity : PrivateActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val pad = (20 * resources.displayMetrics.density).toInt()
        val list = Tasks.lists[Tasks.current(this)]
        setContentView(EditText(this).apply {
            hint = "Add a task to $list"
            textSize = 18f
            background = null
            setTextColor(getColor(R.color.neutral1_50))
            setHintTextColor(getColor(R.color.neutral2_300))
            setPadding(pad, pad, pad, pad)
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE
            inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES
            setOnEditorActionListener { v, _, _ -> if (v.text.isNotBlank()) Tasks.add(this@AddTaskActivity, list, v.text.toString()); finish(); true }
            requestFocus()
        })
        window.setLayout(-1, -2)
    }
}
