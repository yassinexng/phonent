package local.phonent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FitTest {
    private val gb = 1_000_000_000L
    private val small = Fit.Model("small.litertlm", gb)
    private val medium = Fit.Model("medium.litertlm", 2 * gb)
    private val large = Fit.Model("large.litertlm", 4 * gb)

    @Test fun threeGBWithOnlyOversizedFilesNeedsASmallerModel() {
        val choice = Fit.choose(3 * gb, 3 * gb, false, listOf(medium, large))
        assertTrue(choice is Fit.RulesOnly && choice.reason.isNotBlank())
        assertEquals(Fit.Use(small), Fit.choose(3 * gb, 3 * gb, false, listOf(medium, small)))
    }

    @Test fun fourGBNeedsRoomForBothOverheadAndMargin() {
        val exact = 2_600_000_000L // File + overhead + margin on this phone.
        assertEquals(Fit.Use(small), Fit.choose(4 * gb, exact, false, listOf(small)))
        val short = Fit.choose(4 * gb, exact - 1, false, listOf(small))
        assertTrue(short is Fit.NotNow && short.reason.isNotBlank())
    }

    @Test fun sixGBAcceptsHalfButNotOneByteMore() {
        val half = Fit.Model("half.litertlm", 3 * gb)
        val over = Fit.Model("over.litertlm", half.bytes + 1)
        assertEquals(Fit.Use(half), Fit.choose(6 * gb, 6 * gb, false, listOf(over, half)))
    }

    @Test fun eightGBStepsDownWhenOtherAppsNeedMemory() {
        val files = listOf(large, medium, small)
        assertEquals(Fit.Use(large), Fit.choose(8 * gb, 7 * gb, false, files))
        assertEquals(Fit.Use(medium), Fit.choose(8 * gb, 5 * gb, false, files))
        assertEquals(Fit.Use(medium), Fit.choose(8 * gb, 5 * gb, false, files.reversed()))
    }

    @Test fun twelveGBStillHonoursTheLowMemoryFlag() {
        val files = listOf(small, large)
        assertTrue(Fit.choose(12 * gb, 9 * gb, true, files) is Fit.NotNow)
        assertEquals(Fit.Use(large), Fit.choose(12 * gb, 9 * gb, false, files))
    }

    @Test fun missingOrEmptyFilesLeaveOnlyRules() {
        assertTrue(Fit.choose(8 * gb, 5 * gb, false, emptyList()) is Fit.RulesOnly)
        assertTrue(Fit.choose(8 * gb, 5 * gb, false, listOf(small.copy(bytes = 0))) is Fit.RulesOnly)
    }

    @Test fun idleTimeIncreasesAtSixAndEightGB() {
        val short = Fit.idleMs(3 * gb)
        val middle = Fit.idleMs(6 * gb)
        val long = Fit.idleMs(8 * gb)
        assertTrue(short > 0 && short < middle && middle < long)
        assertEquals(short, Fit.idleMs(6 * gb - 1))
        assertEquals(middle, Fit.idleMs(8 * gb - 1))
        assertEquals(long, Fit.idleMs(12 * gb))
    }
}
