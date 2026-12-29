package local.phonent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class WritingTest {
    private val shown = Regex("""\*\*(?=\S)([^*\n]+?)(?<=\S)\*\*""")

    @Test fun halfWrittenBoldHasNoStars() {
        assertEquals("1. **Scrambled eggs**", closed("1. **Scrambled eggs"))
        assertEquals("1. **Scrambled** ", closed("1. **Scrambled "))
        assertEquals("1. **Scrambled eggs**", closed("1. **Scrambled eggs*"))
        assertEquals("1. ", closed("1. **"))
        assertEquals("1. ", closed("1. *"))
        assertEquals("**One** and **two**", closed("**One** and **two"))
        assertEquals("A\n", closed("A\n## "))
    }

    @Test fun finishedTextStaysTheSame() {
        for (s in listOf("", "Hello", "**One** and **two**", "5 * 3 = 15", "# Title\nText", "a\n\nb")) assertEquals(s, closed(s))
    }

    /** Whatever the moment, no raw bold mark is ever on the screen. */
    @Test fun noStarsAtAnyMoment() {
        val whole = "Here are three ideas:\n\n1. **Scrambled eggs with spinach** - quick.\n2. **Egg fried rice** - use *leftovers*.\n### Tip\nServe **hot**."
        for (n in 0..whole.length) assertFalse("at $n: " + whole.take(n), "**" in shown.replace(closed(whole.take(n)), "$1"))
    }
}
