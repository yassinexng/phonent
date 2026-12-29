package local.phonent

import android.content.Context

sealed interface Verdict {
    data object Run : Verdict
    data class Ask(val question: String) : Verdict
    data class Blocked(val reason: String) : Verdict
}

object Access {
    enum class Ability(val label: String) {
        VOICE("Voice"), CAMERA("Camera and photos"), MESSAGES("Messages"), REMINDERS("Reminders and routines"),
        DOCUMENTS("Documents"), APPS("Mini apps"), WEB("Web"), MEMORY("Memory"), PHONE("Phone controls")
    }

    // Options clamps out-of-range indices to an end, so neither end grants Allow.
    enum class Mode(val label: String) { OFF("Off"), ALLOW("Allow"), ASK("Ask") }
    enum class Origin { MODEL, INSTANT, ROUTINE, MINI_APP, MCP }

    /** One per request, shared by all its rounds and nested calls. Never parse or keep outside text. */
    // A model on a computer or service would receive the photo or recording itself, so that always asks.
    class Source(val origin: Origin, val remote: Boolean = false) {
        @Volatile var exposed = false
            private set

        fun <T> read(value: T): T { exposed = true; return value }
    }

    internal enum class Effect { READ, ACT, TAP }
    class Tool internal constructor(val id: String, val ability: Ability, val question: String, private val effect: Effect) {
        val modes = if (effect == Effect.TAP) listOf(Mode.ASK, Mode.OFF) else listOf(Mode.ALLOW, Mode.ASK, Mode.OFF)
        internal val choice = Options.Choice("access.$id", question, Mode.entries.map { it.label }, modes.first().ordinal)

        // Enforce at both ends of storage, including values written outside the settings screen.
        internal fun limit(mode: Mode) = if (effect == Effect.TAP && mode == Mode.ALLOW) Mode.ASK else mode

        internal fun decide(mode: Mode, source: Source): Verdict = when {
            mode == Mode.OFF -> Verdict.Blocked("This tool is off. Turn it on in settings to use it.")
            limit(mode) == Mode.ASK || (source.remote && id == "look_at_latest") || (effect == Effect.ACT && source.exposed) -> Verdict.Ask(question)
            else -> Verdict.Run
        }
    }

    private val builtIn = listOf(
        Tool("record_voice", Ability.VOICE, "Use the microphone?", Effect.ACT),
        Tool("take_photo", Ability.CAMERA, "Open the camera?", Effect.ACT),
        Tool("look_at_latest", Ability.CAMERA, "Read the latest photo, video or recording?", Effect.READ),
        Tool("write_message", Ability.MESSAGES, "Prepare a message to send or share?", Effect.TAP),
        Tool("send_whatsapp", Ability.MESSAGES, "Send or schedule a WhatsApp message?", Effect.TAP),
        Tool("write_email", Ability.MESSAGES, "Prepare an email?", Effect.TAP),
        Tool("dial", Ability.MESSAGES, "Open the dialer?", Effect.ACT),
        Tool("set_alarm", Ability.REMINDERS, "Set an alarm?", Effect.ACT),
        Tool("set_timer", Ability.REMINDERS, "Start a timer?", Effect.ACT),
        Tool("add_event", Ability.REMINDERS, "Add a calendar event?", Effect.ACT),
        Tool("add_task", Ability.REMINDERS, "Add a task?", Effect.ACT),
        Tool("set_reminder", Ability.REMINDERS, "Set a reminder?", Effect.ACT),
        Tool("cancel_reminder", Ability.REMINDERS, "Delete a reminder?", Effect.TAP),
        Tool("read_tasks", Ability.REMINDERS, "Read your tasks?", Effect.READ),
        Tool("finish_task", Ability.REMINDERS, "Mark a task as done?", Effect.ACT),
        Tool("clear_done_tasks", Ability.REMINDERS, "Delete completed tasks?", Effect.TAP),
        Tool("create_document", Ability.DOCUMENTS, "Create a document?", Effect.ACT),
        Tool("run_code", Ability.APPS, "Run code?", Effect.ACT),
        Tool("create_app", Ability.APPS, "Create a mini app?", Effect.ACT),
        Tool("change_app", Ability.APPS, "Change a mini app?", Effect.ACT),
        Tool("open_my_app", Ability.APPS, "Open a mini app?", Effect.ACT),
        Tool("web_search", Ability.WEB, "Search the web?", Effect.ACT),
        Tool("remember", Ability.MEMORY, "Save this in memory?", Effect.ACT),
        Tool("forget", Ability.MEMORY, "Delete this from memory?", Effect.TAP),
        Tool("open_app", Ability.PHONE, "Open an app?", Effect.ACT),
        Tool("flashlight", Ability.PHONE, "Switch the flashlight on or off?", Effect.ACT),
        Tool("set_volume", Ability.PHONE, "Change the volume?", Effect.ACT),
        Tool("media", Ability.PHONE, "Control media playback?", Effect.ACT),
        Tool("find_place", Ability.PHONE, "Show a place on the map?", Effect.ACT),
        Tool("open_settings", Ability.PHONE, "Open phone settings?", Effect.ACT),
        Tool("phone_status", Ability.PHONE, "Check battery, storage and memory?", Effect.READ),
        Tool("set_wallpaper", Ability.PHONE, "Change the wallpaper?", Effect.ACT)
    ).associateBy { it.id }

    // IDs can collide after MCP truncates them. A readOnlyHint is not proof: even a lookup sends arguments.
    private fun connected(c: Context) = Mcp.tools(c).groupBy { it.id }.values.mapNotNull { group ->
        val t = group.singleOrNull() ?: return@mapNotNull null
        val question = if (t.readOnly) "Send this request to the connected server?" else "Let the connected server run this action?"
        Tool(t.id, Ability.WEB, question, Effect.TAP)
    }

    // Without broad storage access, older releases can only read media chosen in the picker.
    private fun supported(id: String) = id != "look_at_latest" || android.os.Build.VERSION.SDK_INT >= 33
    fun tools(c: Context) = builtIn.values.filter { supported(it.id) } + connected(c)
    internal fun question(id: String) = builtIn.getValue(id).question
    /** Where the choices are kept, for the backup. */
    internal val keys get() = builtIn.values.map { it.choice.key }

    private fun find(c: Context, id: String) = builtIn[id]?.takeIf { supported(id) } ?: if (id.startsWith("mcp_")) connected(c).find { it.id == id } else null

    fun set(c: Context, tool: String, mode: Mode) {
        val t = find(c, tool) ?: return
        if (tool == "web_search") Web.mode(c, when (mode) {
            Mode.ALLOW -> Web.Mode.ON
            Mode.ASK -> Web.Mode.ASK
            Mode.OFF -> Web.Mode.OFF
        }) else Options.set(c, t.choice, t.limit(mode).ordinal)
    }

    private fun saved(c: Context, t: Tool): Mode = when {
        t.id == "web_search" -> when (Web.mode(c)) {
            Web.Mode.ON -> Mode.ALLOW
            Web.Mode.ASK -> Mode.ASK
            Web.Mode.OFF -> Mode.OFF
        }
        t.id == "create_document" && !Options.on(c, Options.documents) -> Mode.OFF
        t.id == "run_code" && !Options.on(c, Options.code) -> Mode.OFF
        else -> t.limit(Mode.entries[Options.get(c, t.choice)])
    }

    fun mode(c: Context, tool: String): Mode = runCatching { find(c, tool)?.let { saved(c, it) } }.getOrNull() ?: Mode.OFF

    fun check(c: Context, tool: String, source: Source): Verdict = try {
        val t = find(c, tool)
        if (t == null) Verdict.Blocked("This tool is unavailable. Check the name or reconnect the server.")
        else {
            val mode = saved(c, t)
            val metered = tool == "web_search" && mode == Mode.ALLOW && !Web.free(c)
            t.decide(if (metered) Mode.ASK else mode, source)
        }
    } catch (_: Exception) {
        Verdict.Blocked("I couldn't check access. Check the tool settings and try again.")
    }
}
