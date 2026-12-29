package local.phonent

import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import org.json.JSONArray
import org.json.JSONObject

/** One tool request, whichever model made it. */
internal class Ask(val name: String, val args: JSONObject, val id: String = "", val typed: Boolean = false)

/** The service needs a response for every call ID, but only failures get a second attempt. */
internal fun runCalls(calls: List<Ask>, run: (Ask) -> String, repair: (List<Pair<Ask, String>>) -> List<Ask>): List<Pair<Ask, String>> {
    val first = calls.map { it to run(it) }
    val (failed, done) = first.partition { it.second.startsWith("Failed:") }
    if (failed.isEmpty()) return first
    val pending = failed.toMutableList()
    val second = repair(first).map { call ->
        val previous = done.firstOrNull { (old, _) -> old.name == call.name && old.args.toString() == call.args.toString() }
        val slot = pending.firstOrNull { it.first.name == call.name }
            ?: pending.firstOrNull { it.second.startsWith("Failed: there is no tool called ") }
        when {
            previous != null -> call to previous.second
            slot == null -> call to "Not run"
            else -> { pending.remove(slot); call to run(call) }
        }
    }
    return second + pending
}

internal object Checks {
    private const val HOURS = "h|hrs?|hours?|heures?|horas?|ساعات|ساعة"
    private const val MINUTES = "min|mins|minutes?|minutos?|دقائق|دقايق|دقيقة"
    private const val NUMBER = "\\d+(?:[.,]\\d+)?|an?|one|une?|una?"
    private val soon = Regex("(?<![\\p{L}\\d])(?:in|dans|en|dentro de|بعد) (?:($NUMBER) ?($HOURS)(?:,? (?:and |et |y |و ?)?(\\d+) ?(?:$MINUTES))?|($NUMBER) ?($MINUTES)|(half an hour|une demi-heure|media hora|نصف ساعة)|(ساعتين)|(دقيقتين))(?![\\p{L}\\d])", RegexOption.IGNORE_CASE)
    private val times = setOf("send_whatsapp", "set_reminder", "set_alarm", "add_event")

    /** "In 2 minutes" is worked out here from the person's own words. A small model gets clock sums wrong. */
    fun soon(name: String, args: JSONObject, request: String, now: java.time.LocalDateTime): JSONObject {
        if (name !in times) return args
        val said = soon.findAll(request).singleOrNull() ?: return args
        // Those words can also be part of the message itself: "tell Sam I'm there in 5 minutes".
        if (listOf("text", "title", "label").any { args.optString(it).contains(said.value, true) }) return args
        fun number(i: Int) = said.groupValues[i].replace(',', '.').let { it.toDoubleOrNull() ?: 1.0 }
        val minutes = when {
            said.groupValues[1].isNotEmpty() -> number(1) * 60 + (said.groupValues[3].toIntOrNull() ?: 0)
            said.groupValues[4].isNotEmpty() -> number(4)
            said.groupValues[6].isNotEmpty() -> 30.0
            said.groupValues[7].isNotEmpty() -> 120.0
            else -> 2.0
        }
        if (minutes < 1 || minutes > 60 * 24 * 366) return args
        val at = now.plusSeconds((minutes * 60).toLong()).truncatedTo(java.time.temporal.ChronoUnit.MINUTES)
        val out = JSONObject(args.toString())
        when (name) {
            "set_reminder" -> { out.remove("time"); out.put("in_minutes", minutes) }
            "set_alarm" -> { if (minutes >= 24 * 60) return args; out.put("time", "%02d:%02d".format(java.util.Locale.ROOT, at.hour, at.minute)) }
            "add_event" -> out.put("start", at.toString().take(16))
            else -> out.put("time", at.toString().take(16))
        }
        return out
    }

    private val clock = DateTimeFormatter.ofPattern("H:m").withResolverStyle(ResolverStyle.STRICT)

    fun args(name: String, params: Map<String, String>, optional: Set<String>, choices: Map<String, List<String>>, input: JSONObject): JSONObject {
        val required = params.keys - optional
        val hasPlace = name == "web_search" && !input.isNull("place") && input.optString("place").isNotBlank()
        val out = fields(params, if (hasPlace) required - "query" else required, input)
        for ((key, values) in choices) if (out.has(key)) {
            val value = out.getString(key).trim()
            out.put(key, values.firstOrNull { it.equals(value, true) } ?: error("$key must be one of ${values.joinToString()}"))
        }
        when (name) {
            "add_task" -> out.put("list", Tasks.match(out.optString("list")))
            "web_search" -> out.put("query", Web.query(out.optString("query"), out.getString("kind"), out.optString("place")))
            "set_alarm" -> try {
                out.put("time", LocalTime.parse(out.getString("time").trim(), clock).toString())
            } catch (_: DateTimeParseException) { error("time must be HH:MM") }
            "set_timer" -> require(Math.round(out.getDouble("minutes") * 60) in 1..86400L) { "A timer can last from 1 second to 24 hours" }
            "set_volume" -> require(out.getLong("percent") in 0..100L) { "percent must be 0-100" }
            "add_event" -> {
                date(out, "start")
                require(out.optLong("minutes", 60) in 1..Int.MAX_VALUE.toLong()) { "minutes must be a positive integer" }
            }
            "set_reminder" -> {
                require(out.has("time") || out.has("in_minutes")) { "time or in_minutes is required" }
                if (out.has("in_minutes")) require(out.getDouble("in_minutes") > 0) { "in_minutes must be positive" }
                if (out.has("time")) date(out, "time")
            }
            "send_whatsapp" -> if (out.has("time")) date(out, "time")
        }
        return out
    }

    private fun date(args: JSONObject, key: String) {
        val text = args.getString(key).trim()
        try { LocalDateTime.parse(text) } catch (_: DateTimeParseException) { error("$key must be YYYY-MM-DDTHH:MM") }
        args.put(key, text)
    }

    // Server fields with familiar names don't inherit any of the phone's rules.
    fun mcp(schema: JSONObject, input: JSONObject): JSONObject {
        val properties = schema.optJSONObject("properties") ?: JSONObject()
        val required = schema.optJSONArray("required") ?: JSONArray()
        val keys = (0 until required.length()).map { required.getString(it) }.toSet()
        val params = (properties.keys().asSequence().toSet() + keys).associateWith { properties.optJSONObject(it)?.optString("type").orEmpty() }
        return fields(params, keys, input)
    }

    private fun fields(params: Map<String, String>, required: Set<String>, input: JSONObject): JSONObject {
        val out = JSONObject()
        for ((key, spec) in params) {
            val value = input.opt(key)
            if (input.isNull(key) || value is String && value.isBlank()) {
                require(key !in required) { "$key is missing" }
                continue
            }
            val type = spec.substringBefore('|')
            fun wrong(): Nothing = error("$key must be of type $type")
            out.put(key, when (type) {
                "string" -> value as? String ?: wrong()
                "boolean" -> value as? Boolean ?: wrong()
                "object" -> value as? JSONObject ?: wrong()
                "array" -> value as? JSONArray ?: wrong()
                "number", "integer" -> {
                    if (value !is Number && value !is String) wrong()
                    val number = value.toString().trim().replace(',', '.').toBigDecimalOrNull() ?: wrong()
                    if (type == "integer") try { number.longValueExact() } catch (_: ArithmeticException) { wrong() }
                    else number.toDouble().takeIf { it.isFinite() } ?: wrong()
                }
                else -> value
            })
        }
        return out
    }
}
