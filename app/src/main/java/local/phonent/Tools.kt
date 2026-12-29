package local.phonent

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.Settings
import android.view.KeyEvent
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import org.json.JSONArray
import org.json.JSONObject

/** What the agent can do. Messages and calls only open a draft; the person sends them. */
class Tools(private val c: Context) {
    /** Screens to open once the agent has finished, so it isn't cut off half way. */
    val opens = mutableListOf<Intent>()

    /** A tool as the model reads it. Free of the model library, so it can be tested on a computer. */
    interface Described { fun json(): JSONObject }

    private class Spec(val name: String, val about: String, val params: Map<String, String>, val optional: Set<String> = emptySet(),
                       val choices: Map<String, List<String>> = emptyMap()) : Described {
        override fun json() = JSONObject().put("name", name).put("description", about).put(
            "parameters", JSONObject().put("type", "object")
                .put("properties", JSONObject().apply {
                    params.forEach { (k, v) ->
                        val (type, text) = v.split("|", limit = 2)
                        put(k, JSONObject().put("type", type).put("description", text))
                    }
                })
                .put("required", JSONArray(params.keys - optional))
        )
    }

    private val specs = listOf(
        Spec("open_app", "Open an app installed on the phone.", mapOf("name" to "string|App name")),
        Spec("set_alarm", "Set an alarm at a clock time.", mapOf("time" to "string|24-hour time as HH:MM, for example 06:45", "label" to "string|Label"), setOf("label")),
        Spec("set_timer", "Start a countdown timer.", mapOf("minutes" to "number|Length in minutes, for example 5 or 0.5", "label" to "string|Label"), setOf("label")),
        Spec("flashlight", "Turn the flashlight on or off.", mapOf("on" to "boolean|true for on")),
        Spec("set_volume", "Set the media volume.", mapOf("percent" to "integer|0-100")),
        Spec("media", "Control the music or video that is playing.", mapOf("action" to "string|play_pause, next or previous"),
            choices = mapOf("action" to listOf("play_pause", "next", "previous"))),
        Spec("add_event", "Prepare a calendar event.", mapOf("title" to "string|Title", "start" to "string|Start as YYYY-MM-DDTHH:MM", "minutes" to "integer|Length in minutes"), setOf("minutes")),
        Spec("write_message", "Draft an SMS or a text to share. Only when asked to write or text someone a message; never for tasks or WhatsApp.", mapOf("text" to "string|Message text", "phone" to "string|Phone number or contact name, if given"), setOf("phone")),
        Spec("send_whatsapp", "Send a WhatsApp message to a contact. The user confirms it on screen.", mapOf("person" to "string|Contact name exactly as the user said it", "text" to "string|The message exactly as the user worded it, unchanged", "time" to "string|Only if it should be sent later: YYYY-MM-DDTHH:MM"), setOf("time")),
        Spec("write_email", "Draft an email. The user sends it from their mail app.", mapOf("to" to "string|Email address or contact name, if given", "subject" to "string|Subject", "body" to "string|The complete email text"), setOf("to")),
        Spec("dial", "Call a phone number or a contact.", mapOf("phone" to "string|Phone number or contact name")),
        Spec("web_search", "Look up live information online: weather, news, prices, results, or facts you are not sure of. Never for sums or things you know well.",
            mapOf("query" to "string|Short search words, in English if possible", "kind" to "string|weather, news or facts", "place" to "string|City, for weather"), setOf("place"),
            mapOf("kind" to listOf("weather", "news", "facts"))),
        Spec("find_place", "Show a place on the map.", mapOf("place" to "string|Place or address")),
        Spec("open_settings", "Open a settings page.", mapOf("page" to "string|wifi, bluetooth, display, sound, battery, storage, apps or main"),
            choices = mapOf("page" to listOf("wifi", "bluetooth", "display", "sound", "battery", "storage", "apps", "main"))),
        Spec("phone_status", "Read battery, free storage and free memory.", emptyMap()),
        Spec("add_task", "Add one task, reminder or note to the person's task pad. For several tasks, call it once for each.", mapOf("text" to "string|The task", "list" to "string|Today, Projects or Révisions"), setOf("list")),
        Spec("set_reminder", "Send the user a notification at a time.", mapOf("text" to "string|What to do, without 'remind me'", "time" to "string|YYYY-MM-DDTHH:MM, for a clock time or date", "in_minutes" to "number|Instead of time, when they said in some minutes or hours"), setOf("time", "in_minutes")),
        Spec("cancel_reminder", "Delete a reminder.", mapOf("text" to "string|The reminder")),
        Spec("remember", "Keep a lasting fact about the user, when they say remember.", mapOf("fact" to "string|One short sentence without a subject like 'the user', for example: Sister is called Lina")),
        Spec("forget", "Delete something remembered.", mapOf("fact" to "string|What to forget")),
        Spec("read_tasks", "Read the task pad.", emptyMap()),
        Spec("finish_task", "Tick off a task.", mapOf("text" to "string|The task")),
        Spec("clear_done_tasks", "Remove the ticked tasks from the pad.", emptyMap()),
        Spec("look_at_latest", "See or hear the newest photo, video or sound file on the phone, to answer a question about it.", mapOf("kind" to "string|image, video or audio"),
            choices = mapOf("kind" to listOf("image", "video", "audio"))),
        Spec("set_wallpaper", "Change the phone's wallpaper.", mapOf("wallpaper" to "string|dark, light, next, or one of ${Vibe.all.joinToString { it.name }}", "screen" to "string|home, lock or both"), setOf("screen"),
            mapOf("screen" to listOf("home", "lock", "both"))),
        Spec("create_document", "Make a PDF, Word document, slides or a poster image as a file. Never ask for more details first; fill them in sensibly.", mapOf("kind" to "string|pdf, docx, pptx or image", "title" to "string|Title", "content" to "string|A brief of at most 20 words: topic, audience, special wishes. Never the text itself"),
            choices = mapOf("kind" to listOf("pdf", "docx", "pptx", "image"))),
        Spec("run_code", "Run JavaScript to compute something long or exact, or when the user asks to run code. No internet or files.", mapOf("code" to "string|JavaScript that prints its result with console.log")),
        Spec("create_app", "Build a new small app, game or tool that the person asked for.", mapOf("name" to "string|Short app name", "description" to "string|Everything the app must do, in detail")),
        Spec("change_app", "Change an app that you built before.", mapOf("name" to "string|App name", "change" to "string|What to change")),
        Spec("open_my_app", "Open an app that you built before.", mapOf("name" to "string|App name")),
    )

    private class Lent(val t: Mcp.Tool) : Described {
        override fun json() = JSONObject().put("name", t.id).put("description", t.about.take(200)).put("parameters", t.schema)
    }
    /** The tools that are switched on, with at most `lent` from MCP servers. */
    fun specs(lent: Int): List<Described> = specs.filter { enabled(it.name) } + runCatching { Mcp.tools(c) }.getOrDefault(emptyList())
        .groupBy { it.id }.values.mapNotNull { it.singleOrNull() }.take(lent).map(::Lent)
    private fun enabled(name: String) = Access.mode(c, name) != Access.Mode.OFF
    fun json() = JSONArray(specs(40).map { JSONObject().put("type", "function").put("function", it.json()) })

    /** A clock time that passed today means tomorrow. An earlier date is a question, never a guess. */
    fun at(time: String, now: LocalDateTime = LocalDateTime.now()): Long {
        var t = LocalDateTime.parse(time.take(16))
        require(t.toLocalDate() >= now.toLocalDate()) { "${t.toLocalDate()} has already passed. Ask the user which date they mean" }
        if (t < now) t = t.plusDays(1)
        return t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }

    /** Brain's special handlers and ordinary tools share the same gate. */
    fun run(name: String, args: JSONObject, handle: (JSONObject, Mcp.Tool?) -> String? = { _, _ -> null }): String {
        val result = try {
            val lent = if (name.startsWith("mcp_")) Mcp.tools(c).firstOrNull { it.id == name } else null
            val clean = if (lent != null) Checks.mcp(lent.schema, args) else {
                val spec = specs.firstOrNull { it.name == name } ?: error("there is no tool called $name")
                require(enabled(name)) { "$name is switched off" }
                Checks.args(name, spec.params, spec.optional, spec.choices, args)
            }
            // Ask about past dates before even requesting contacts or opening a draft.
            if ((name == "send_whatsapp" || name == "set_reminder") && clean.has("time")) at(clean.getString("time"))
            handle(clean, lent) ?: ActionLog(c).track(name, expected = wanted(name, clean)) { execute(name, clean) }
        } catch (e: Exception) {
            "Failed: ${e.message ?: e.javaClass.simpleName}"
        }
        return if (result.startsWith("Failed:")) result + hint(name) else result
    }

    /** What the phone should read back afterwards, so undo knows the change was ours. */
    private fun wanted(name: String, args: JSONObject): String? = when (name) {
        "flashlight" -> args.getBoolean("on").toString()
        "set_volume" -> Math.round(c.getSystemService(AudioManager::class.java).getStreamMaxVolume(AudioManager.STREAM_MUSIC) * args.getInt("percent") / 100f).toString()
        else -> null
    }

    private fun execute(name: String, args: JSONObject): String =
        when (name) {
            "open_app" -> openApp(args.getString("name"))
            "set_alarm" -> {
                val (h, m) = LocalTime.parse(args.getString("time")).run { hour to minute }
                c.startActivity(clock(AlarmClock.ACTION_SET_ALARM, args).putExtra(AlarmClock.EXTRA_HOUR, h).putExtra(AlarmClock.EXTRA_MINUTES, m))
                "Alarm set for %02d:%02d".format(h, m)
            }
            "set_timer" -> {
                val s = Math.round(args.getDouble("minutes") * 60).toInt()
                c.startActivity(clock(AlarmClock.ACTION_SET_TIMER, args).putExtra(AlarmClock.EXTRA_LENGTH, s))
                "Timer started for " + listOf(s / 3600 to "h", s / 60 % 60 to "min", s % 60 to "s").filter { it.first > 0 }.joinToString(" ") { "${it.first} ${it.second}" }
            }
            "flashlight" -> {
                val cameras = c.getSystemService(CameraManager::class.java)
                val id = cameras.cameraIdList.first { cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
                cameras.setTorchMode(id, args.getBoolean("on"))
                "Flashlight " + if (args.getBoolean("on")) "on" else "off"
            }
            "set_volume" -> {
                val audio = c.getSystemService(AudioManager::class.java)
                val p = args.getInt("percent").coerceIn(0, 100)
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) * p / 100f), 0)
                "Media volume set to $p%"
            }
            "media" -> {
                val key = when (args.getString("action")) {
                    "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
                    "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                    else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                }
                val audio = c.getSystemService(AudioManager::class.java)
                for (a in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) audio.dispatchMediaKeyEvent(KeyEvent(a, key))
                "Sent ${args.getString("action")} to the player"
            }
            "add_event" -> {
                val start = LocalDateTime.parse(args.getString("start").take(16)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                opens += Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                    .putExtra(CalendarContract.Events.TITLE, args.getString("title"))
                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
                    .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, start + args.optInt("minutes", 60) * 60_000L)
                "Event ready. The person still has to tap Save"
            }
            "write_message" -> {
                val phone = number(args.optString("phone"))
                opens += if (phone.isNotBlank()) Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", phone, null)).putExtra("sms_body", args.getString("text"))
                else Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, args.getString("text")), null)
                "Draft ready. The person still has to send it"
            }
            "write_email" -> {
                val to = args.optString("to").let { if ('@' in it || it.isBlank()) it else People.email(c, it) ?: "" }
                opens += Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + Uri.encode(to))).putExtra(Intent.EXTRA_SUBJECT, args.optString("subject")).putExtra(Intent.EXTRA_TEXT, args.getString("body"))
                "Email ready. Check it and tap Send in your mail app"
            }
            "dial" -> open(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number(args.getString("phone")), null)), "Number ready. The person still has to tap Call")
            "find_place" -> open(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(args.getString("place")))), "Opening the map")
            "open_settings" -> open(Intent(when (args.getString("page").lowercase()) {
                "wifi" -> Settings.ACTION_WIFI_SETTINGS
                "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
                "display" -> Settings.ACTION_DISPLAY_SETTINGS
                "sound" -> Settings.ACTION_SOUND_SETTINGS
                "battery" -> Intent.ACTION_POWER_USAGE_SUMMARY
                "storage" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
                "apps" -> Settings.ACTION_APPLICATION_SETTINGS
                else -> Settings.ACTION_SETTINGS
            }), "Opening settings")
            "phone_status" -> {
                val memory = ActivityManager.MemoryInfo().also { c.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
                val battery = c.getSystemService(BatteryManager::class.java)
                "Battery ${battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)}%" + (if (battery.isCharging) ", charging" else "") +
                    ", ${StatFs(Environment.getDataDirectory().path).availableBytes / 1_000_000_000} GB storage free, " +
                    "%.1f GB memory free".format(memory.availMem / 1e9)
            }
            "add_task" -> args.getString("list").let { Tasks.add(c, it, args.getString("text")); "Added to $it: ${args.getString("text")}" }
            "set_reminder" -> {
                val wait = args.optDouble("in_minutes", 0.0)
                val at = if (wait > 0) Math.addExact(System.currentTimeMillis(), (wait * 60_000).toLong())
                    else at(args.getString("time"))
                Reminders.add(c, args.getString("text"), at).let { "I'll remind you ${Reminders.say(it.at)}: ${it.text}" }
            }
            "cancel_reminder" -> Reminders.all(c).let { all -> all.firstOrNull { it.text.contains(args.getString("text"), true) } ?: all.singleOrNull()?.takeIf { vague(args.getString("text")) } }
                ?.let { Reminders.cancel(c, it.id); "Reminder deleted: ${it.text}" } ?: "Failed: no reminder like that"
            "remember" -> args.getString("fact").trim().let { Memory.add(c, it); "I'll remember: $it" }
            "forget" -> Memory.find(c, args.getString("fact"))?.let { Memory.remove(c, it); "Forgotten: $it" } ?: "Failed: I don't have that in memory"
            "read_tasks" -> Tasks.all(c).takeLast(40).joinToString("\n") { "${it.list}: ${it.text}" + if (it.done) " (done)" else "" }.ifEmpty { "The task pad is empty" }
            "finish_task" -> Tasks.all(c).firstOrNull { !it.done && it.text.contains(args.getString("text"), true) }
                ?.let { Tasks.set(c, it, true); "Done: ${it.text}" } ?: "Failed: no open task like that"
            "set_wallpaper" -> "Wallpaper set to ${Vibe.choose(c, args.getString("wallpaper"), args.optString("screen"))}"
            "clear_done_tasks" -> { Tasks.clearDone(c); "Finished tasks removed" }
            "open_my_app" -> MiniApps.find(c, args.getString("name"))?.let { open(MiniApps.intent(c, it), "Opening ${MiniApps.title(it)}") }
                ?: "Failed: no such app. Existing: ${MiniApps.list(c).joinToString()}"
            else -> "Failed: there is no tool called $name"
        }

    /** What to tell the model after a bad call, so it can correct itself. */
    fun hint(name: String) = specs.firstOrNull { it.name == name }?.let { " Call $name again with: " + it.params.entries.joinToString { p -> "${p.key} (${p.value.substringAfter('|')})" } } ?: ""

    /** A number stays as it is; a name is looked up. */
    private fun number(who: String): String {
        if (who.isBlank() || who.count(Char::isDigit) > 2) return who
        val people = People.find(c, who)
        return when (people.size) { 1 -> people[0].number; 0 -> error("there is no contact called $who"); else -> error("several contacts match: ${people.take(5).joinToString { it.name }}") }
    }

    /** "My reminder" means the only one there is, but "the dentist" must match. */
    private fun vague(text: String) = Regex("[^\\p{L}\\p{N}]+").split(Instant.fold(text)).all { it in setOf("", "the", "my", "a", "this", "that", "last", "it", "reminder",
        "le", "la", "mon", "ce", "un", "dernier", "rappel", "el", "mi", "este", "ultimo", "recordatorio", "تذكير", "التذكير", "تذكيري", "هذا") }
    private fun open(intent: Intent, result: String): String { opens += intent; return result }

    private fun clock(action: String, args: JSONObject) = Intent(action).putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        .putExtra(AlarmClock.EXTRA_MESSAGE, args.optString("label")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun openApp(name: String): String {
        fun plain(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        val query = plain(name)
        val pm = c.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
        val hit = apps.firstOrNull { plain(it.first) == query }
            ?: apps.filter { query.isNotEmpty() && plain(it.first).startsWith(query) }.minByOrNull { it.first.length }
            ?: apps.firstOrNull { query.length > 2 && (query in plain(it.first) || query in it.second) }
            ?: return MiniApps.find(c, name)?.let { open(MiniApps.intent(c, it), "Opening ${MiniApps.title(it)}") } ?: "Failed: $name is not installed"
        return open(pm.getLaunchIntentForPackage(hit.second)!!, "Opening ${hit.first}")
    }
}
