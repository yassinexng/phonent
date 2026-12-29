package local.phonent

import android.content.Context
import java.util.Locale

/** The interface in other languages. English text is the key, so anything missing stays readable. */
object Words {
    val codes = listOf("", "en", "fr", "ar", "es")
    internal var language = "en"; private set
    private var words = emptyMap<String, String>()
    private var shapes = emptyList<Pair<Regex, String>>()
    val rtl get() = language == "ar"

    fun load(c: Context) {
        language = codes[Options.get(c, Options.language)].ifEmpty { Locale.getDefault().language }
        val column = listOf("fr", "ar", "es").indexOf(language) + 1
        val rows = if (column == 0) emptyList() else listOf("words.tsv", "answers.tsv").flatMap { file ->
            c.assets.open(file).bufferedReader().useLines { l -> l.map { it.replace("\\n", "\n").split('\t') }.filter { it.size == 4 }.toList() }
        }
        words = rows.associate { it[0] to it[column] }
        // "{}" stands for a name or number that changes.
        shapes = rows.filter { "{}" in it[0] }.map { r -> Regex(r[0].split("{}").joinToString("(.+)") { Regex.escape(it) }, RegexOption.DOT_MATCHES_ALL) to r[column] }
    }
    fun say(s: String): String {
        if (words.isEmpty()) return s
        words[s]?.let { return it }
        for ((shape, to) in shapes) shape.matchEntire(s)?.let { m -> return m.groupValues.drop(1).fold(to) { t, v -> t.replaceFirst("{}", v) } }
        return s
    }
}
