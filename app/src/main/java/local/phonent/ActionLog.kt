package local.phonent

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.provider.AlarmClock
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray

/** Run on a worker. Only the history screen, after a tap, should call undo/delete/clear. */
class ActionLog internal constructor(private val file: File, private val state: State, private val key: () -> SecretKey) {
    constructor(c: Context) : this(File(c.noBackupFilesDir, "actions.log"), Phone(c), ::undoKey)

    enum class Source { CHAT, WIDGET, AUTOMATION, SCREEN }
    enum class Kind { TASKS, REMINDERS, FACTS, VOLUME, FLASHLIGHT, APP, NONE }
    internal interface State {
        fun lock(kind: Kind): Any
        fun read(kind: Kind, target: String): String
        fun restore(kind: Kind, target: String, before: String)
    }

    data class Entry(val id: String, val time: Long, val tool: String, val source: Source, val result: String,
                     val failed: Boolean, val kind: Kind, val undone: Boolean = false) {
        val how: String get() = when {
            undone -> "Already undone"
            kind != Kind.NONE -> "Undo"
            failed -> "Nothing to undo"
            tool == "set_alarm" -> "Android can't undo this alarm. Open Clock → Alarms."
            tool == "set_timer" -> "Android can't undo this timer. Open Clock → Timers."
            tool == "set_wallpaper" -> "Android can't restore the wallpaper. Open wallpaper settings."
            tool in changes -> "Undo unavailable. Check the current value."
            else -> "Android can't undo this here. Check the app you used."
        }

        fun screen(): Intent? = when (tool) {
            "set_alarm" -> Intent(AlarmClock.ACTION_SHOW_ALARMS)
            "set_timer" -> Intent(AlarmClock.ACTION_SHOW_TIMERS)
            "set_wallpaper" -> Intent(Intent.ACTION_SET_WALLPAPER)
            "set_volume" -> Intent(Settings.ACTION_SOUND_SETTINGS)
            else -> null
        }
    }

    data class History(val entries: List<Entry>, val note: String?)
    private data class Row(val e: Entry, val sealed: String) {
        fun line() = with(e) { listOf(id, time, tool, source, encode(result.toByteArray()), failed, kind, undone, sealed).joinToString("\t") + "\n" }
    }
    private class Journal(val rows: MutableList<Row>, val trimmed: Boolean)

    // A newline commits a record. Discard an incomplete tail before the next append.
    private fun load(): Journal {
        val text = if (file.exists()) file.readText() else ""
        val complete = text.take(text.lastIndexOf('\n') + 1)
        if (complete.length != text.length) file.swap(complete)
        val rows = linkedMapOf<String, Row>()
        for (line in complete.lineSequence()) {
            if (line.isEmpty() || line == "trimmed") continue
            if (line.startsWith("-")) {
                val id = line.drop(1)
                rows[id]?.let { rows[id] = Row(it.e.copy(undone = true), "") }
            } else {
                val a = line.split('\t')
                val e = Entry(a[0], a[1].toLong(), a[2], Source.valueOf(a[3]), decode(a[4]).decodeToString(),
                    a[5].toBooleanStrict(), Kind.valueOf(a[6]), a[7].toBooleanStrict())
                rows[e.id] = Row(e, a[8])
            }
        }
        return Journal(rows.values.toMutableList(), complete.startsWith("trimmed\n"))
    }

    // Compact only at the bound or on explicit erasure, so deleted details really leave the file.
    private fun compact(j: Journal) = file.swap(buildString {
        if (j.trimmed || j.rows.size > LIMIT) append("trimmed\n")
        j.rows.takeLast(LIMIT).forEach { append(it.line()) }
    })

    fun history(): History = synchronized(mutex) {
        val j = load()
        History(j.rows.asReversed().map { it.e }, if (j.trimmed) "Older actions were removed. Only the last 500 are kept." else null)
    }

    fun clear() = synchronized(mutex) { file.swap("") }

    /** A restored backup replaced the files, so older changes to them can no longer be undone. */
    fun expire() = synchronized(mutex) {
        val j = load()
        j.rows.replaceAll { if (it.e.kind == Kind.VOLUME || it.e.kind == Kind.FLASHLIGHT) it else Row(it.e.copy(kind = Kind.NONE), "") }
        compact(j)
    }
    fun delete(id: String) = synchronized(mutex) {
        val j = load()
        if (j.rows.removeAll { it.e.id == id }) compact(j)
    }

    /** Never accept free-form labels, arguments or exception messages as metadata. */
    fun <T> track(name: String, source: Source = Source.CHAT, target: String = "", privateResults: Boolean = false,
                  expected: String? = null,
                  action: () -> T): T {
        val tool = when {
            name in changes || name in other -> name
            name.startsWith("mcp_") -> "mcp"
            else -> "unknown"
        }
        val kind = changes[tool] ?: Kind.NONE
        fun perform(): T {
            fun snapshot() = if (kind == Kind.NONE) null else runCatching { state.read(kind, target) }.getOrNull()
            val before = snapshot()
            val outcome = runCatching(action)
            val result = outcome.getOrNull() as? String ?: ""
            val failed = outcome.isFailure || result.startsWith("Failed") || result.startsWith("Not sent") ||
                result.startsWith("Written for ") && ", but not sent." in result ||
                (tool == "look_at_latest" && outcome.getOrNull() == null)
            val after = if (before != null) snapshot() else null
            val short = when {
                privateResults && result.isNotBlank() -> result.lineSequence().first().take(120)
                failed -> "Failed"
                kind == Kind.VOLUME && after?.toIntOrNull() != null -> after
                kind == Kind.FLASHLIGHT && after == "true" -> "On"
                kind == Kind.FLASHLIGHT && after == "false" -> "Off"
                else -> "Done"
            }
            val id = UUID.randomUUID().toString()
            synchronized(mutex) {
                val sealed = if (before == null || after == null || before == after || (expected != null && after != expected)) "" else runCatching {
                    seal("$id:$kind", listOf(target, digest(after), before).joinToString("\u0000"))
                }.getOrDefault("")
                val e = Entry(id, System.currentTimeMillis(), tool, source, short, failed, if (sealed.isEmpty()) Kind.NONE else kind)
                val row = Row(e, sealed)
                val j = load()
                if (j.rows.size < LIMIT) file.appendText(row.line()) else { j.rows.add(row); compact(j) }
            }
            return outcome.getOrThrow()
        }
        return if (kind == Kind.NONE) perform() else synchronized(state.lock(kind)) { perform() }
    }

    fun undo(id: String): String = try {
        val kind = synchronized(mutex) { load().rows.firstOrNull { it.e.id == id }?.e?.kind } ?: Kind.NONE
        synchronized(state.lock(kind)) {
            synchronized(mutex) inner@{
                val rows = load().rows
                val i = rows.indexOfFirst { it.e.id == id }
                if (i < 0) return@inner "Nothing to undo"
                val e = rows[i].e
                if (e.undone || kind == Kind.NONE) return@inner e.how
                fun unpack(row: Row) = open("${row.e.id}:$kind", row.sealed).split('\u0000', limit = 3)
                val (target, expected, before) = unpack(rows[i])
                // Also reject a later logged change that happens to have the same final value.
                if (rows.drop(i + 1).any { !it.e.undone && it.e.kind == kind && unpack(it).first() == target } ||
                    digest(state.read(kind, target)) != expected) return@inner "Changed since then. Nothing was overwritten."
                state.restore(kind, target, before)
                check(state.read(kind, target) == before)
                file.appendText("-$id\n")
                "Undone"
            }
        }
    } catch (_: Exception) { "Couldn't undo. Check the current value and try again." }

    // Only the authenticated undo envelope holds old private values, never the displayed entry.
    private fun seal(label: String, value: String): String = Cipher.getInstance("AES/GCM/NoPadding").run {
        init(Cipher.ENCRYPT_MODE, key())
        updateAAD(label.toByteArray())
        encode(iv + doFinal(value.toByteArray()))
    }
    private fun open(label: String, value: String): String = Cipher.getInstance("AES/GCM/NoPadding").run {
        val bytes = decode(value)
        init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        updateAAD(label.toByteArray())
        doFinal(bytes, 12, bytes.size - 12).decodeToString()
    }

    private companion object {
        val mutex = Any()
        const val LIMIT = 500
        fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
        fun decode(text: String): ByteArray = Base64.getDecoder().decode(text)
        fun digest(text: String) = encode(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))
        val changes = mapOf("add_task" to Kind.TASKS, "finish_task" to Kind.TASKS, "clear_done_tasks" to Kind.TASKS,
            "set_reminder" to Kind.REMINDERS, "cancel_reminder" to Kind.REMINDERS, "schedule_whatsapp" to Kind.REMINDERS,
            "remember" to Kind.FACTS, "forget" to Kind.FACTS, "set_volume" to Kind.VOLUME, "flashlight" to Kind.FLASHLIGHT,
            "create_app" to Kind.APP, "change_app" to Kind.APP, "delete_app" to Kind.APP)
        val other = setOf("open_app", "set_alarm", "set_timer", "media", "add_event", "write_message", "send_whatsapp",
            "write_email", "dial", "web_search", "find_place", "open_settings", "phone_status", "read_tasks", "look_at_latest",
            "set_wallpaper", "create_document", "run_code", "open_my_app")
    }
}

private fun undoKey(): SecretKey {
    val alias = "phonent.action.undo"
    val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    return store.getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
        init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        generateKey()
    }
}

private class Phone(private val c: Context) : ActionLog.State {
    override fun lock(kind: ActionLog.Kind): Any = when (kind) {
        ActionLog.Kind.TASKS -> Tasks
        ActionLog.Kind.REMINDERS -> Reminders
        ActionLog.Kind.FACTS -> Memory
        ActionLog.Kind.APP -> MiniApps
        else -> kind
    }

    private fun data(kind: ActionLog.Kind, target: String): File = when (kind) {
        ActionLog.Kind.APP -> {
            require(target.matches(Regex("[a-z0-9-]{1,40}")))
            File(c.filesDir, "apps/$target.html")
        }
        ActionLog.Kind.TASKS, ActionLog.Kind.REMINDERS, ActionLog.Kind.FACTS -> File(c.filesDir, kind.name.lowercase() + ".json")
        else -> error("No file")
    }

    private val cameras get() = c.getSystemService(CameraManager::class.java)
    private fun camera() = cameras.cameraIdList.first { cameras.getCameraCharacteristics(it)[CameraCharacteristics.FLASH_INFO_AVAILABLE] == true }

    // Android supplies the current torch state on registration. Never guess that it was off.
    private fun torch(): Boolean {
        val id = camera()
        val value = CompletableFuture<Boolean>()
        val callback = object : CameraManager.TorchCallback() {
            override fun onTorchModeChanged(cameraId: String, enabled: Boolean) { if (cameraId == id) value.complete(enabled) }
        }
        cameras.registerTorchCallback({ it.run() }, callback)
        return try { value.get(1, TimeUnit.SECONDS) } finally { cameras.unregisterTorchCallback(callback) }
    }

    override fun read(kind: ActionLog.Kind, target: String): String = when (kind) {
        ActionLog.Kind.VOLUME -> c.getSystemService(AudioManager::class.java).getStreamVolume(AudioManager.STREAM_MUSIC).toString()
        ActionLog.Kind.FLASHLIGHT -> torch().toString()
        else -> data(kind, target).let { if (it.exists()) it.readText() else if (kind == ActionLog.Kind.APP) "" else "[]" }
    }

    override fun restore(kind: ActionLog.Kind, target: String, before: String) {
        when (kind) {
            ActionLog.Kind.VOLUME -> c.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_MUSIC, before.toInt(), 0)
            ActionLog.Kind.FLASHLIGHT -> cameras.setTorchMode(camera(), before.toBooleanStrict())
            ActionLog.Kind.APP -> if (before.isEmpty()) MiniApps.delete(c, target) else {
                val app = data(kind, target)
                val deleted = !app.exists()
                app.swap(before)
                if (deleted) c.getSystemService(ShortcutManager::class.java).enableShortcuts(listOf(target))
            }
            ActionLog.Kind.TASKS -> { data(kind, target).swap(before); TasksWidget.refresh(c) }
            ActionLog.Kind.FACTS -> data(kind, target).swap(before)
            ActionLog.Kind.REMINDERS -> {
                val old = JSONArray(before)
                val times = (0 until old.length()).associate { old.getJSONObject(it).run { getInt("id") to getLong("at") } }
                val current = Reminders.all(c)
                val added = current.filter { it.id !in times }
                val removed = times.filterKeys { id -> current.none { it.id == id } }
                check(removed.values.all { it > System.currentTimeMillis() })
                added.forEach { Reminders.cancel(c, it.id); c.getSystemService(NotificationManager::class.java).cancel(it.id) }
                data(kind, target).swap(before)
                if (removed.isNotEmpty()) Reminders.restore(c)
            }
            ActionLog.Kind.NONE -> error("Nothing to undo")
        }
    }
}
