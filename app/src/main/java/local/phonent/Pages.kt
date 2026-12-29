package local.phonent

import java.text.Normalizer
import kotlin.math.ln
import kotlin.math.roundToInt

class Page(val number: Int, val text: String) {
    val unreadable = text.isBlank()
}

object Pages {
    private fun label(number: Int) = "[p. $number] "

    class Selection internal constructor(pages: List<Page>, val passages: List<Page>) {
        val text = passages.joinToString("\n") { label(it.number) + it.text }
        val shown: Set<Int> = passages.mapTo(linkedSetOf()) { it.number }
        val unreadable = pages.filter { it.unreadable }.map { it.number }
        val omitted = pages.filter { !it.unreadable && it.number !in shown }.map { it.number }
        val partial: List<Int>
        init {
            val lengths = passages.groupingBy { it.number }.fold(0) { n, part -> n + part.text.length }
            partial = pages.filter { it.number in shown && lengths[it.number] != it.text.length }.map { it.number }
        }
    }

    // Word and plain text have no stable printed page numbers. Keep paragraphs intact,
    // even when a single paragraph will need several search windows.
    internal fun sections(text: String): List<Page> {
        val pages = mutableListOf<Page>()
        var start = 0
        var end = 0
        val breaks = charArrayOf('\r', '\n')
        while (end < text.length) {
            val newline = text.indexOfAny(breaks, end)
            var next = if (newline < 0) text.length else newline + 1
            if (text.getOrNull(newline) == '\r' && text.getOrNull(next) == '\n') next++
            if (end > start && next - start > 2400) {
                pages.add(Page(pages.size + 1, text.substring(start, end)))
                start = end
            }
            end = next
        }
        pages.add(Page(pages.size + 1, text.substring(start)))
        return pages
    }

    private val word = Regex("""[\p{L}\p{M}\p{Nd}]+""")
    private val marks = Regex("""[\p{M}ـ]+""")
    private fun plain(value: String): String {
        val lower = value.lowercase()
        if (lower.all { it.code < 128 }) return lower
        val base = Normalizer.normalize(lower, Normalizer.Form.NFD).replace(marks, "")
        val folded = buildString {
            for (c in base) append(when (c) {
                'ٱ' -> 'ا'
                'ة' -> 'ه'
                'ى' -> 'ي'
                in '٠'..'٩', in '۰'..'۹' -> '0' + c.digitToInt()
                else -> c
            })
        }
        return if (folded.length >= 4) folded.removePrefix("ال") else folded
    }

    // Keep both possible stems: cafés -> cafe, meses -> mes.
    private fun forms(s: String) = buildList {
        add(s)
        if (s.length >= 4 && s.endsWith('s') && !s.endsWith("ss")) add(s.dropLast(1))
        if (s.length >= 5 && s.endsWith("es")) add(s.dropLast(2))
        if (s.length >= 5 && s.endsWith("ies")) add(s.dropLast(3) + "y")
        if (s.length >= 5 && s.endsWith("ces")) add(s.dropLast(3) + "z")
        if (s.endsWith("eaux")) add(s.dropLast(1))
        if (s.endsWith("aux")) add(s.dropLast(3) + "al")
    }

    private val filler = ("a an the this that these those it its is was were are be do does did will can you me please " +
        "what when where which how why who in on to at from of for and or about tell give say says document file text " +
        "le la les l un une ce cet cette ces du des de d au aux et ou en dans que qu quel quelle quels quelles est sont " +
        "comment pourquoi sur pour moi texte fichier el los las una este esta estos estas del y o es son a que cual cuales " +
        "como cuando donde por para sobre documento archivo texto ما ماذا متي اين كيف من هو هي في عن علي هذا هذه و او هل مستند ملف نص")
        .split(' ').toSet()
    private val general = ("summarise summarize summary overview recap highlights tldr explain read " +
        "resume resumer resumez apercu synthese explique resumen resumir resumelo explica لخص تلخيص ملخص اشرح").split(' ').toSet()
    private val topics = ("report paper presentation slides book article whole entire short brief concise quick " +
        "rapport livre informe libro تقرير كتاب عرض").split(' ').toSet()
    private val overviews = setOf("key points", "main points", "main ideas", "points cles", "puntos principales", "اهم نقاط")

    private const val WINDOW = 1000
    private const val STEP = 840
    private class Span(val page: Page, val start: Int, val end: Int) {
        val hits = mutableMapOf<String, IntRange>()
        val cost get() = label(page.number).length + end - start + 1
        val context get() = hits.values.minOf { minOf(it.first - start, end - it.last - 1) }
    }

    /** The budget includes page labels and separators. Only general requests sample without a match. */
    fun rank(pages: List<Page>, question: String, budget: Int): Selection {
        val readable = pages.filterNot { it.unreadable }.sortedBy { it.number }
        if (budget < 8 || readable.isEmpty()) return Selection(pages, emptyList())
        val words = word.findAll(question).map { plain(it.value) }.filter { it.isNotBlank() && it !in filler }.toSet()
        val terms = words - general
        val summary = question.isBlank() || question.trim().removeSuffix("?").equals("what is this about", true) ||
            (words.any { it in general } && terms.all { it in topics }) || terms.joinToString(" ") in overviews
        if (!summary && terms.isEmpty()) return Selection(pages, emptyList())

        val frequencies = mutableMapOf<String, Int>()
        val spans = if (summary) spread(readable, budget) else matches(readable, terms, frequencies)
        val chosen = mutableListOf<Span>()
        var left = budget
        for ((i, span) in spans.withIndex()) {
            if (left < 8) break
            val page = span.page
            val share = if (summary) left / (spans.size - i) else left
            val room = share - label(page.number).length - (if (chosen.isEmpty()) 0 else 1)
            if (room <= 0) continue
            var start = span.start
            var end = span.end
            if (end - start > room) {
                // With little space left, keep the rarest match rather than the start of the window.
                val hit = span.hits.minByOrNull { frequencies.getValue(it.key) }?.value
                if (hit != null) {
                    if (hit.last - hit.first + 1 > room) continue
                    start = ((hit.first + hit.last + 1 - room) / 2).coerceIn(start, end - room)
                } else if (i == spans.lastIndex && i > 0) start = end - room
                end = start + room
            }
            if (page.text[start].isLowSurrogate()) start++
            if (page.text[end - 1].isHighSurrogate()) end--
            if (start >= end || page.text.subSequence(start, end).isBlank()) continue
            if (chosen.isNotEmpty()) left--
            left -= label(page.number).length + end - start
            chosen.add(Span(page, start, end))
        }

        // Join neighbouring windows so overlapping evidence is not repeated in the prompt.
        val merged = mutableListOf<Span>()
        for (span in chosen.sortedWith(compareBy({ it.page.number }, { it.start }))) {
            val last = merged.lastOrNull()
            if (last != null && last.page == span.page && last.end >= span.start) {
                merged[merged.lastIndex] = Span(last.page, last.start, maxOf(last.end, span.end))
            } else merged.add(span)
        }
        return Selection(pages, merged.map { Page(it.page.number, it.page.text.substring(it.start, it.end)) })
    }

    private fun matches(pages: List<Page>, terms: Set<String>, frequencies: MutableMap<String, Int>): List<Span> {
        val aliases = mutableMapOf<String, String>()
        for (term in terms) for (form in forms(term)) aliases[form] = term
        val spans = mutableListOf<Span>()
        for (page in pages) {
            val seen = mutableSetOf<String>()
            val windows = mutableMapOf<Int, Span>()
            // Tokenize once per page: a window boundary must never turn part of a word into a match.
            for (match in word.findAll(page.text)) {
                val s = plain(match.value)
                val key = aliases[s] ?: if (s.endsWith('s') || s.endsWith('x')) {
                    forms(s).firstNotNullOfOrNull { aliases[it] }
                } else null
                if (key == null) continue
                if (seen.add(key)) frequencies[key] = (frequencies[key] ?: 0) + 1
                val pos = match.range
                val index = pos.first / STEP
                for (j in maxOf(0, index - 1)..index) {
                    val start = j * STEP
                    if (j < index && start + WINDOW <= pos.last) continue
                    if (j > 0 && start - STEP + WINDOW >= page.text.length) continue
                    val span = windows.getOrPut(j) { Span(page, start, minOf(page.text.length, start + WINDOW)) }
                    span.hits.putIfAbsent(key, pos)
                }
            }
            // The same hit can end one window and sit well inside the next. Keep the
            // surrounding context once, leaving budget for other evidence.
            for (span in windows.values) {
                val last = spans.lastOrNull()
                if (last != null && last.page == page && last.hits == span.hits) {
                    if (span.context > last.context) spans[spans.lastIndex] = span
                } else spans.add(span)
            }
        }
        // Count each term once per page, so repetition and overlap cannot inflate its importance.
        val weights = frequencies.mapValues { (_, count) -> 1.0 + ln(pages.size.toDouble() / count) }
        return spans.sortedByDescending { span -> span.hits.keys.sumOf { weights.getValue(it) } }
    }

    private fun spread(pages: List<Page>, budget: Int): List<Span> {
        val whole = pages.map { Span(it, 0, it.text.length) }
        val cost = whole.sumOf { it.cost.toLong() }
        if (cost - 1 <= budget) return whole
        val spans = pages.flatMap { page ->
            val size = page.text.length
            val n = (size + WINDOW - 1) / WINDOW
            List(n) { i -> Span(page, (i.toLong() * size / n).toInt(), ((i + 1L) * size / n).toInt()) }
        }
        val average = spans.sumOf { it.cost.toLong() } / spans.size
        val count = maxOf(minOf(3, budget / 24), (budget / average).toInt()).coerceIn(1, spans.size)
        return List(count) { i -> spans[(i.toDouble() * spans.lastIndex / maxOf(1, count - 1)).roundToInt()] }
    }

    private val mark = Regex("""\[\s*p\.\s*(\p{Nd}+)\s*]""", RegexOption.IGNORE_CASE)
    fun citations(answer: String, shown: Set<Int>): Set<Int> = mark.findAll(answer)
        .mapNotNull { it.groupValues[1].toIntOrNull() }.filter { it in shown }.toSet()

    fun removeInvented(answer: String, shown: Set<Int>): String = mark.replace(answer) {
        if (it.groupValues[1].toIntOrNull() in shown) it.value else ""
    }.trimEnd()
}
