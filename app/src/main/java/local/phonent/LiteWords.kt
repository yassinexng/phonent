package local.phonent

import java.text.Normalizer
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.TextStyle
import java.util.Locale
import org.json.JSONObject

internal object LiteWords {
    private val marks = Regex("[\\p{M}ـ]+")
    private val word = Regex("[\\p{L}\\p{N}]+")

    fun fold(text: String): String {
        val plain = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFKD).replace(marks, "")
        return buildString(plain.length) {
            for (c in plain) append(when (c) {
                'ى', 'ی' -> 'ي'
                'ة' -> 'ه'
                'ٱ' -> 'ا'
                '٫' -> '.'
                '’' -> '\''
                in '٠'..'٩', in '۰'..'۹' -> c.digitToInt().digitToChar()
                else -> c
            })
        }
    }

    fun tokens(text: String) = word.findAll(fold(text).replace("to-do", "todo"))
        .map { it.value.removePrefix("ال") }.toSet()

    // Match the longest number first: five alone isn't present in twenty-five.
    private val spoken = Regex("\\p{L}+(?:[ -]\\p{L}+){0,3}")
    private fun digits(text: String): String = buildString {
        var i = 0
        while (i < text.length) {
            val match = spoken.matchAt(text, i)
            if (match == null) { append(text[i++]); continue }
            var phrase = match.value
            while (true) {
                val n = Instant.spokenNumber(phrase.replace('ه', 'ة'))
                val end = phrase.lastIndexOfAny(charArrayOf(' ', '-'))
                if (n != null || end < 0) {
                    append(n?.toString() ?: phrase)
                    i += phrase.length
                    break
                }
                phrase = phrase.take(end)
            }
        }
    }

    private val phone = Regex("\\+?\\d(?:[ ().-]*\\d)*")
    private val space = Regex("\\s+")
    private fun named(text: String, value: String): Boolean {
        val name = fold(value.trim()).replace(space, " ")
        if (name.isBlank()) return false
        if (phone.matches(name)) return phone.findAll(text).any { it.value.filter(Char::isDigit) == name.filter(Char::isDigit) }
        return Regex("(?<![\\p{L}\\d])${Regex.escape(name)}(?![\\p{L}\\d])").containsMatchIn(text)
    }

    private val amount = Regex("(?<![\\d:.,])(\\d+(?:[.,]\\d+)?)(?!\\d|[:.,]\\d)" +
        "(?:[ -]?(hours?|hrs?|heures?|horas?|h|ساعه|ساعات|seconds?|secs?|secondes?|segundos?|seg|s|ثواني?|ثانيه)\\b)?")
    private fun number(text: String, key: String, wanted: Double) = amount.findAll(text).any {
        val (digits, unit) = it.destructured
        val n = digits.replace(',', '.').toDoubleOrNull() ?: return@any false
        when {
            unit.isEmpty() -> n == wanted
            key == "percent" -> false
            unit.first() == 's' || unit.first() == 'ث' -> n / 60 == wanted
            else -> n * 60 == wanted
        }
    }

    private val clock = Regex("(?<![\\d:.,])(\\d{1,2})(?:(?::| *h *)(\\d{1,2}))?(?: *(a\\.?m|p\\.?m|ص|م)\\b)?(?![\\d:]|[.,]\\d|\\p{L})")
    private fun time(text: String, value: String, now: LocalDateTime): Boolean {
        val at = if ('T' in value) LocalDateTime.parse(value) else null
        var rest = text
        if (at != null) {
            val day = at.toLocalDate()
            val tomorrow = Regex("\\b(tomorrow|demain|manana|غدا|بكره)\\b").containsMatchIn(text)
            val dates = listOf("en", "fr", "ar", "es").flatMap { lang ->
                val month = fold(day.month.getDisplayName(TextStyle.FULL, Locale.forLanguageTag(lang)))
                listOf("${day.dayOfMonth} $month ${day.year}", "$month ${day.dayOfMonth} ${day.year}",
                    "${day.dayOfMonth} de $month de ${day.year}")
            }
            // Don't borrow an hour from a day or month in the date.
            val date = dates.firstOrNull { named(text, it) } ?: day.toString().takeIf { it in text }
            if (date != null) rest = text.replace(date, " ")
            else if (Regex("\\d{4}").containsMatchIn(text) || day != now.toLocalDate().plusDays(if (tomorrow) 1 else 0)) return false
        }
        val wanted = at?.toLocalTime() ?: LocalTime.parse(value)
        val plain = rest.replace(Regex("\\b(noon|midi|mediodia|الظهر)\\b"), "12:00")
            .replace(Regex("\\b(midnight|minuit|medianoche|منتصف الليل)\\b"), "00:00")
        return clock.findAll(plain).any {
            val (h, m, period) = it.destructured
            val hour = when (period.firstOrNull()) {
                'p', 'م' -> h.toInt() % 12 + 12
                'a', 'ص' -> h.toInt() % 12
                else -> h.toInt()
            }
            hour == wanted.hour && (m.toIntOrNull() ?: 0) == wanted.minute && wanted.second == 0
        }
    }

    fun grounded(request: String, name: String, args: JSONObject, now: LocalDateTime): Boolean {
        val text = fold(request).replace(space, " ")
        val numbers by lazy { digits(text) }
        val direct by lazy { Instant.read(request, now)?.takeIf { it.tool == name }?.fields }
        val relative by lazy { Checks.soon(name, args, request, now) }
        return args.keys().asSequence().all { key ->
            val value = args.get(key)
            when {
                key in setOf("name", "person", "phone", "to", "place", "title", "label") -> named(text, value.toString())
                key == "time" || key == "start" -> when {
                    direct?.containsKey(key) == true -> direct?.get(key) == value
                    relative !== args -> relative.opt(key) == value
                    else -> time(numbers, value.toString(), now)
                }
                value is Number -> {
                    val parsed = direct?.get(key) as? Number
                    if (parsed != null) parsed.toDouble() == value.toDouble()
                    else number(numbers, key, value.toDouble())
                }
                else -> true
            }
        }
    }
}
