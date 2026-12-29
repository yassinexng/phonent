package local.phonent

import java.time.LocalDateTime
import org.json.JSONObject

/** The offer and the one clarification belong to the person's request, not to a model turn. */
internal class LiteRequest(private val tools: Tools, private val text: String) {
    val offered = tools.shortlist(text)
    private var asked = false
    private var approved: Ask? = null

    fun confirmOnce(call: Ask, ask: () -> Boolean): Boolean {
        if (asked) return approved === call
        asked = true
        if (!ask()) return false
        approved = call
        return true
    }

    private fun question(call: Ask, args: JSONObject): String {
        val action = Words.say(Access.question(call.name))
        // A long draft must not push the recipient or scheduled time out of view.
        val prose = setOf("text", "body", "content", "description", "subject", "query", "label")
        val details = args.keys().asSequence().sortedBy { it in prose }.joinToString(" · ") { key ->
            val value = args.get(key).toString().trim().replace(Regex("\\s+"), " ")
            when (key) {
                "percent" -> "$value%"
                "minutes", "in_minutes" -> "$value min"
                else -> value
            }
        }
        val summary = if (details.length > 100) details.take(99) + "…" else details
        return if (summary.isBlank()) action else "$action\n$summary"
    }

    /** Check the whole batch before dispatch. A yes cannot make malformed arguments valid. */
    fun run(calls: List<Ask>, confirm: (String) -> Boolean, reply: (String) -> Unit,
            dispatch: (Ask) -> String): List<Pair<Ask, String>>? {
        fun stop(message: String): Nothing? { reply(message); return null }
        if (calls.any { it.name !in offered }) return stop("Okay, I didn't run it.")
        val now = LocalDateTime.now()
        val ready = calls.map { call ->
            val args = runCatching { tools.checked(call) }.getOrNull()
            if (args == null || !LiteWords.grounded(text, call.name, args, now)) {
                if (asked || !confirmOnce(call) { confirm(question(call, args ?: call.args)) }) return stop("Okay, I didn't do that.")
                if (args == null) return stop("That didn't work. Nothing was changed.")
                // A yes is for exactly the values on screen, not a later clock correction.
                call
            } else Ask(call.name, Checks.soon(call.name, args, text, now), call.id, call.typed)
        }
        return ready.map { it to dispatch(it) }
    }
}
