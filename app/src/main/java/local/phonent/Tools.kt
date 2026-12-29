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

    private class Spec(val name: String, val brief: String, cues: String,
                       val about: String, val params: Map<String, String>, val optional: Set<String> = emptySet(),
                       val choices: Map<String, List<String>> = emptyMap()) : Described {
        val words by lazy { LiteWords.tokens(cues) }
        fun check(args: JSONObject) = Checks.args(name, params, optional, choices, args)
        override fun json() = schema(false)
        fun schema(lite: Boolean) = JSONObject().put("name", name).put("description", if (lite) brief else about).put(
            "parameters", JSONObject().put("type", "object")
                .put("properties", JSONObject().apply {
                    params.forEach { (k, v) ->
                        val (type, text) = v.split("|", limit = 2)
                        val description = if (lite) text.substringAfter('|') else text.substringBefore('|')
                        put(k, JSONObject().put("type", type).put("description", description))
                    }
                })
                .put("required", JSONArray(params.keys - optional))
        )
    }

    private val specs = listOf(
        Spec("open_app", "Launch installed app", "open launch start app ouvre lance demarre appli application abre abreme inicia aplicacion افتح افتحلي تطبيق opening use run ouvrir ouvrez lancer utilise abrir abra lanza ejecuta usa شغل فتح افتحي",
            "Open an app installed on the phone.", mapOf("name" to "string|App name")),
        Spec("set_alarm", "Set clock alarm", "alarm alrm wake reveil reveille alarme alarma despiertame منبه منبها ايقظني صحيني نبهني alarms awake reveiller reveils alarmes alarmas despierta despertar despertador despiertenme ايقظيني صحني استيقظ استيقاظ منبهي",
            "Set an alarm at a clock time.", mapOf("time" to "string|24-hour time as HH:MM, for example 06:45|HH:MM (24h)", "label" to "string|Label"), setOf("label")),
        Spec("set_timer", "Start countdown", "timer countdown minuteur minuterie temporizador مؤقت مؤقتا تايمر timers count minute minutes compte rebours chrono chronometre cuenta atras cronometro minuto minutos عداد تنازلي دقيقة دقائق",
            "Start a countdown timer.", mapOf("minutes" to "number|Length in minutes, for example 5 or 0.5|Duration in minutes", "label" to "string|Label"), setOf("label")),
        Spec("flashlight", "Switch flashlight", "flashlight torch flash lampe torche linterna مصباح كشاف فلاش light lights lumiere eclaire luz ضوء نور",
            "Turn the flashlight on or off.", mapOf("on" to "boolean|true for on")),
        Spec("set_volume", "Set media volume", "volume mute unmute son volumen silencia sonido صوت اكتم louder quieter loud sound silent silence fort baisse monte augmente diminue sube baja alto bajo ارفع اخفض خفض صامت",
            "Set the media volume.", mapOf("percent" to "integer|0-100")),
        Spec("media", "Control playback", "play pause resume skip music song playback track musique lecture reprends chanson morceau piste pausa reanuda musica cancion pista تشغيل موسيقى اغنية مقطع استأنف songs tune tunes next previous listen stop musiques titre suivante suivant precedente precedent ecouter mets siguiente anterior canciones reproduce pon escuchar اغاني تالي تالية سابق سابقة شغل اوقف",
            "Control the music or video that is playing.", mapOf("action" to "string|play_pause, next or previous"),
            choices = mapOf("action" to listOf("play_pause", "next", "previous"))),
        Spec("add_event", "Add calendar event", "calendar event appointment meeting agenda calendrier evenement reunion rendez calendario evento cita reunion تقويم موعد اجتماع حدث meetings events appointments schedule book rdv planifie programme prevois citas reuniones programa agendar agendame eventos مواعيد اجتماعا موعدا اجتماعات جدول حجز احجز",
            "Prepare a calendar event.", mapOf("title" to "string|Title", "start" to "string|Start as YYYY-MM-DDTHH:MM|YYYY-MM-DDTHH:MM", "minutes" to "integer|Length in minutes"), setOf("minutes")),
        Spec("write_message", "Draft SMS", "sms text message texto mensaje رسالة نصية messages write send tell ecris envoie envoyer dis escribe envia manda dile mensajes اكتب ارسل ابعث قل راسل رسائل",
            "Draft an SMS or a text to share. Only when asked to write or text someone a message; never for tasks or WhatsApp.", mapOf("text" to "string|Message text", "phone" to "string|Phone number or contact name, if given|Number or contact"), setOf("phone")),
        Spec("send_whatsapp", "Send WhatsApp message", "whatsapp whats واتساب واتس بالواتساب send envoie envia manda ارسل ابعث واتسابي",
            "Send a WhatsApp message to a contact. The user confirms it on screen.", mapOf("person" to "string|Contact name exactly as the user said it|Exact contact name", "text" to "string|The message exactly as the user worded it, unchanged|Exact message", "time" to "string|Only if it should be sent later: YYYY-MM-DDTHH:MM|Later: YYYY-MM-DDTHH:MM"), setOf("time")),
        Spec("write_email", "Draft email", "email mail courriel correo بريد ايميل emails write send ecris envoie courriels correos electronico escribe envia بريدا اكتب ارسل",
            "Draft an email. The user sends it from their mail app.", mapOf("to" to "string|Email address or contact name, if given|Address or contact", "subject" to "string|Subject", "body" to "string|The complete email text|Full message"), setOf("to")),
        Spec("dial", "Dial contact", "dial call ring appelle appeler compose llama llamar marca اتصل كلم اتصال phone calling telephone telephoner appel appels llame llamada telefonea marcar هاتف رن اتصلي مكالمة",
            "Call a phone number or a contact.", mapOf("phone" to "string|Phone number or contact name|Number or contact")),
        Spec("web_search", "Search current facts", "search web online weather forecast news prices results score meteo actualites infos prix cherche recherche tiempo clima noticias precios resultados busca internet طقس اخبار اسعار سعر نتائج ابحث انترنت latest rain temperature temps pluie pleut dernieres match taux lluvia llueve temperatura partido ultimas مطر حرارة مباراة اخر",
            "Look up live information online: weather, news, prices, results, or facts you are not sure of. Never for sums or things you know well.",
            mapOf("query" to "string|Short search words, in English if possible|Search words", "kind" to "string|weather, news or facts", "place" to "string|City, for weather"), setOf("place"),
            mapOf("kind" to listOf("weather", "news", "facts"))),
        Spec("find_place", "Show on map", "map maps directions navigate nearby carte plans itineraire adresse mapa mapas ruta direccion خريطة خرائط عنوان طريق nearest closest route way proche chemin trouve itineraires cerca cercano llegar llevame اقرب قريب",
            "Show a place on the map.", mapOf("place" to "string|Place or address")),
        Spec("open_settings", "Open phone settings", "settings wifi bluetooth brightness parametres reglages luminosite ajustes configuracion brillo اعدادات سطوع بلوتوث واي setting configuration parametre reglage ajuste اعداد",
            "Open a settings page.", mapOf("page" to "string|wifi, bluetooth, display, sound, battery, storage, apps or main|wifi/bluetooth/display/sound/battery/storage/apps/main"),
            choices = mapOf("page" to listOf("wifi", "bluetooth", "display", "sound", "battery", "storage", "apps", "main"))),
        Spec("phone_status", "Battery, storage, memory", "battery charge charged charging storage memory ram status recharge chargee carga cargado cargada شحن الشحن مشحون batterie stockage memoire etat bateria almacenamiento memoria estado بطارية تخزين ذاكرة حالة space free full espace libre plein espacio lleno مساحة",
            "Read battery, free storage and free memory.", emptyMap()),
        Spec("add_task", "Add task or note", "task todo list note remind tache liste rappelle nota tarea pendiente lista recuerdame مهمة ملاحظة قائمة قائمتي لقائمتي للمهام ذكرني tasks add jot shopping taches ajoute ajouter noter courses anota apunta anade agrega tareas compras اضف سجل دون مهام تسوق",
            "Add one task, reminder or note to the person's task pad. For several tasks, call it once for each.", mapOf("text" to "string|The task", "list" to "string|Today, Projects or Révisions"), setOf("list")),
        Spec("set_reminder", "Remind at time", "remind reminder notify rappelle rappel recordatorio recuerdame avisame ذكرني فكرني تذكير تذكيرا reminders alert rappeler rappels previens alerte recuerda recordar recordarme recordatorios avisa ذكريني تذكرني نبهني نبهيني",
            "Send the user a notification at a time.", mapOf("text" to "string|What to do, without 'remind me'|What to do", "time" to "string|YYYY-MM-DDTHH:MM, for a clock time or date|YYYY-MM-DDTHH:MM", "in_minutes" to "number|Instead of time, when they said in some minutes or hours|Delay instead of time"), setOf("time", "in_minutes")),
        Spec("cancel_reminder", "Delete reminder", "cancel reminder annule rappel cancela recordatorio الغ تذكير",
            "Delete a reminder.", mapOf("text" to "string|The reminder")),
        Spec("remember", "Remember personal fact", "remember memorize retiens memorise souviens recuerda memoriza تذكر احفظ افتكر remembers keep mind retenir oublie recuerde acuerdate guarda احفظي تذكري تنس",
            "Keep a lasting fact about the user, when they say remember.", mapOf("fact" to "string|One short sentence without a subject like 'the user', for example: Sister is called Lina|Short personal fact")),
        Spec("forget", "Forget saved fact", "forget oublie olvida انس انسى",
            "Delete something remembered.", mapOf("fact" to "string|What to forget")),
        Spec("read_tasks", "List tasks", "tasks list taches liste tareas lista مهام مهامي قائمة",
            "Read the task pad.", emptyMap()),
        Spec("finish_task", "Mark task done", "done finish complete tick termine coche fait termina completa hecha marca انهي اكمل تمت",
            "Tick off a task.", mapOf("text" to "string|The task")),
        Spec("clear_done_tasks", "Delete completed tasks", "completed finished done clear terminees faites supprime completadas hechas borra مكتملة منتهية احذف",
            "Remove the ticked tasks from the pad.", emptyMap()),
        Spec("look_at_latest", "Inspect latest media", "photo video image picture audio recording enregistrement foto imagen grabacion صورة فيديو تسجيل",
            "See or hear the newest photo, video or sound file on the phone, to answer a question about it.", mapOf("kind" to "string|image, video or audio"),
            choices = mapOf("kind" to listOf("image", "video", "audio"))),
        Spec("set_wallpaper", "Change wallpaper", "wallpaper background fond fondo خلفية",
            "Change the phone's wallpaper.", mapOf("wallpaper" to "string|dark, light, next, or one of ${Vibe.all.joinToString { it.name }}|dark, light or next", "screen" to "string|home, lock or both"), setOf("screen"),
            mapOf("screen" to listOf("home", "lock", "both"))),
        Spec("create_document", "Create document or slides", "pdf docx pptx document slides poster presentation affiche diaporama documento diapositivas cartel presentacion مستند وثيقة شرائح ملصق",
            "Make a PDF, Word document, slides or a poster image as a file. Never ask for more details first; fill them in sensibly.", mapOf("kind" to "string|pdf, docx, pptx or image|pdf/docx/pptx/image", "title" to "string|Title", "content" to "string|A brief of at most 20 words: topic, audience, special wishes. Never the text itself|Brief, max 20 words"),
            choices = mapOf("kind" to listOf("pdf", "docx", "pptx", "image"))),
        Spec("run_code", "Run JavaScript", "javascript code script codigo كود شيفرة calculate compute percent calcule calculer pourcent calcula calcular احسب نسبة",
            "Run JavaScript to compute something long or exact, or when the user asks to run code. No internet or files.", mapOf("code" to "string|JavaScript that prints its result with console.log|JavaScript with console.log")),
        Spec("create_app", "Build mini app", "app game tracker build appli application jeu aplicacion juego تطبيق تطبيقا لعبة create make tool calculator website cree creer fabrique construis outil calculatrice crea hazme haz construye herramienta calculadora اصنع انشئ اعمل برنامج",
            "Build a new small app, game or tool that the person asked for.", mapOf("name" to "string|Short app name", "description" to "string|Everything the app must do, in detail|App requirements")),
        Spec("change_app", "Edit mini app", "app modify edit appli application modifie aplicacion modifica تطبيق عدل",
            "Change an app that you built before.", mapOf("name" to "string|App name", "change" to "string|What to change")),
        Spec("open_my_app", "Open mini app", "app mini game appli application jeu aplicacion juego تطبيق تطبيقي لعبة",
            "Open an app that you built before.", mapOf("name" to "string|App name")),
    )

    private class Lent(val t: Mcp.Tool) : Described {
        override fun json() = JSONObject().put("name", t.id).put("description", t.about.take(200)).put("parameters", t.schema)
    }
    /** The tools that are switched on, with at most `lent` from MCP servers. */
    fun specs(lent: Int): List<Described> = specs.filter { enabled(it.name) } + runCatching { Mcp.tools(c) }.getOrDefault(emptyList()).take(lent).map(::Lent)
    private fun enabled(name: String) = Access.mode(c, name) != Access.Mode.OFF
    fun json(offered: List<Described>? = null) = JSONArray((offered ?: specs(40)).map { JSONObject().put("type", "function").put("function", it.json()) })

    /** Keep the same offer for every round, even if settings change during the request. */
    internal fun shortlist(text: String): Map<String, Described> {
        val plain = LiteWords.tokens(text)
        // Arabic writes "and", "with", "for" and "the" onto the next word.
        val words = plain + plain.filter { it.length > 4 }.map { it.replace(Regex("^[وفبكل]?(?:ال|لل)|^[وفب]"), "") }
        val ranked = specs.mapNotNull { spec ->
            val hits = spec.words.count { it in words }
            if (hits > 0 && enabled(spec.name)) spec to hits else null
        }.sortedByDescending { it.second }.map { it.first }
        if (ranked.isEmpty()) return emptyMap()
        val web = specs.single { it.name == "web_search" }
        val selected = ranked.filter { it != web }.take(6) + listOfNotNull(web.takeIf { enabled(it.name) })
        return selected.associate { spec -> spec.name to object : Described {
            override fun json() = spec.schema(true)
        } }
    }

    internal fun checked(call: Ask) = specs.single { it.name == call.name }.check(call.args)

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
                spec.check(args)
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
            "cancel_reminder" -> Reminders.all(c).let { all -> all.firstOrNull { it.text.contains(args.getString("text"), true) } ?: all.singleOrNull() }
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
    fun hint(name: String) = specs.firstOrNull { it.name == name }?.let { " Call $name again with: " + it.params.entries.joinToString { p -> "${p.key} (${p.value.substringAfter('|').substringBefore('|')})" } } ?: ""

    /** A number stays as it is; a name is looked up. */
    private fun number(who: String): String {
        if (who.isBlank() || who.count(Char::isDigit) > 2) return who
        val people = People.find(c, who)
        return when (people.size) { 1 -> people[0].number; 0 -> error("there is no contact called $who"); else -> error("several contacts match: ${people.take(5).joinToString { it.name }}") }
    }

    private fun open(intent: Intent, result: String): String { opens += intent; return result }

    private fun clock(action: String, args: JSONObject) = Intent(action).putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        .putExtra(AlarmClock.EXTRA_MESSAGE, args.optString("label")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Only an exact name counts here, so no sentence can open an app by accident. */
    internal fun installed(name: String): Boolean {
        val pm = c.packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .any { it.loadLabel(pm).toString().equals(name, ignoreCase = true) }
    }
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
