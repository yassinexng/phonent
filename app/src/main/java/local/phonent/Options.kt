package local.phonent

import android.content.Context
import java.io.File
import org.json.JSONArray

/** Choices from the settings page. */
object Options {
    class Choice(val key: String, val name: String, val values: List<String>, val start: Int = 0)
    class Switch(val key: String, val name: String, val start: Boolean = true)
    val tone = Choice("tone", "Tone", listOf("Natural", "Concise", "Detailed", "Friendly", "Formal"))
    val length = Choice("length", "Reply length", listOf("Short", "Medium", "Long"))
    val creativity = Choice("creativity", "Creativity", listOf("Exact", "Balanced", "Creative"), 1)
    val language = Choice("language", "Language", listOf("Phone language", "English", "Français", "العربية", "Español"))
    val thinking = Switch("thinking", "Show thinking and steps")
    val tokens = Switch("tokens", "Show token count", false)
    val avatar = Switch("avatar", "Animated avatar")
    val buttons = Switch("buttons", "Reply buttons")
    val documents = Switch("documents", "Make documents")
    val code = Switch("code", "Run code")
    // Device protection must not be imported from a backup.
    val appLock = Switch("appLock", "App lock", false)
    val switches = listOf(thinking, tokens, avatar, buttons, documents, code)

    private fun prefs(c: Context) = c.getSharedPreferences("options", 0)
    fun get(c: Context, o: Choice) = prefs(c).getInt(o.key, o.start).coerceIn(o.values.indices)
    fun set(c: Context, o: Choice, i: Int) = prefs(c).edit().putInt(o.key, i).apply()
    fun on(c: Context, s: Switch) = prefs(c).getBoolean(s.key, s.start)
    fun flip(c: Context, s: Switch) = prefs(c).edit().putBoolean(s.key, !on(c, s)).apply()

    /** Whether the connected service answers instead of the model on the phone. */
    fun useApi(c: Context) = prefs(c).getBoolean("api", false) && Api.load(c).ready
    fun useApi(c: Context, on: Boolean) = prefs(c).edit().putBoolean("api", on).apply()

    /** Any LiteRT-LM file in this folder can be chosen. */
    fun folder(c: Context): File = c.getExternalFilesDir(null)!!
    fun models(c: Context) = folder(c).listFiles { f -> f.extension == "litertlm" }.orEmpty().sortedBy { it.name }
    internal fun preferred(c: Context) = prefs(c).getString("model", "")
    fun model(c: Context): File = models(c).let { all -> all.firstOrNull { it.name == preferred(c) } ?: all.firstOrNull() ?: File(folder(c), "model.litertlm") }
    fun model(c: Context, f: File) = prefs(c).edit().putString("model", f.name).apply()

    fun temperature(c: Context) = listOf(.05, .2, .8)[get(c, creativity)]

    /** How replies should read, in words for the model. */
    fun style(c: Context) = listOf(" Reply in one or two short plain sentences.", " Reply in three to five sentences.", " Reply fully, in a few short paragraphs.")[get(c, length)] +
        listOf("", " Say only what matters.", " Explain your reasons.", " Sound warm and friendly.", " Be formal and polite.")[get(c, tone)] +
        notes(c).let { if (it.isEmpty()) "" else " The user's wishes about replies: ${it.joinToString("; ")}." }

    private fun notes(c: Context) = JSONArray(prefs(c).getString("notes", "[]")).let { a -> List(a.length()) { a.getString(it) } }
    fun note(c: Context, wish: String) = prefs(c).edit().putString("notes", JSONArray((listOf(wish.take(120)) + notes(c)).take(4)).toString()).apply()
}
