package local.phonent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VibeTest {
    private val saved = mutableMapOf<String, String>()
    private fun choose(wish: String, screens: Int = Vibe.HOME): Vibe.Gradient {
        val choice = Vibe.pick(wish, screens, saved)!!
        saved.putAll(Vibe.changes(choice, screens))
        return choice
    }

    @Test fun moodsStayInTheirGroup() {
        saved["wallpaper"] = "dark-crypt-lights.jpg"
        val light = List(Vibe.all.size) { choose("light") }
        val dark = List(Vibe.all.size) { choose("dark") }
        assertTrue(light.all { it.light } && light.distinct().size >= 4)
        assertTrue(dark.none { it.light } && dark.distinct().size >= 4)
    }

    @Test fun namesSelectExactly() {
        for (wall in Vibe.all.reversed()) {
            assertEquals(wall, choose(wall.name))
            assertEquals(wall, choose(" ${wall.name.uppercase()} "))
        }
    }

    @Test fun nextStaysInItsMoodAndCountsEachScreenApart() {
        val dark = Vibe.all.filterNot { it.light }
        choose(dark.last().name, Vibe.HOME or Vibe.LOCK)
        assertEquals(dark[0], choose("next", Vibe.LOCK))
        assertEquals(dark[1], choose("next", Vibe.LOCK))
        for (wall in dark) assertEquals(wall, choose("next", Vibe.HOME))
        assertEquals(dark[2], choose("next", Vibe.LOCK))
        assertTrue(choose("light one", Vibe.LOCK).light)
        assertTrue(choose("next", Vibe.LOCK).light)
    }

    @Test fun retiredNameStartsAgainAndUnknownWishIsRefused() {
        saved["wallpaper"] = "light-first-snow.jpg"
        assertEquals(Vibe.all.first(), choose("next"))
        assertNull(Vibe.pick("a picture of cats", Vibe.HOME, saved))
    }

    @Test fun averageBrightnessUsesAllChannelsAndPixels() {
        assertFalse(Vibe.isLight(intArrayOf(-1, 0, 0)))
        assertTrue(Vibe.isLight(intArrayOf(0, -1, -1)))
        assertFalse(Vibe.isLight(intArrayOf(0x7F7F7F)))
        assertTrue(Vibe.isLight(intArrayOf(0x808080)))
        assertTrue(Vibe.isLight(intArrayOf(0x00FF00)))
        assertFalse(Vibe.isLight(intArrayOf(0x0000FF)))
    }
}
