package local.phonent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    // Phones sold with 6 and 8 GB report less, so the limits are 5 and 7.
    @Test fun idleTimeIncreasesAtSixAndEightGB() {
        val short = Fit.idleMs(3 * gb)
        val middle = Fit.idleMs(5_500_000_000L)
        val long = Fit.idleMs(7_400_000_000L)
        assertTrue(short > 0 && short < middle && middle < long)
        assertEquals(short, Fit.idleMs(5 * gb - 1))
        assertEquals(middle, Fit.idleMs(5 * gb))
        assertEquals(middle, Fit.idleMs(6 * gb))
        assertEquals(middle, Fit.idleMs(7 * gb - 1))
        assertEquals(long, Fit.idleMs(7 * gb))
        assertEquals(long, Fit.idleMs(8 * gb))
        assertEquals(long, Fit.idleMs(12 * gb))
        assertTrue(Fit.lite(5 * gb - 1))
        assertFalse(Fit.lite(5_500_000_000L))
    }

    @Test fun normalPhonesLoadWithLittleFreeMemory() {
        val usual = Fit.Model("usual.litertlm", 2_500_000_000L)
        assertEquals(Fit.Use(usual), Fit.choose(7_600_000_000L, 3_500_000_000L, false, listOf(usual)))
        assertEquals(Fit.Use(usual), Fit.choose(5_500_000_000L, 1_500_000_000L, false, listOf(usual)))
        assertTrue(Fit.choose(7_600_000_000L, 3_500_000_000L, true, listOf(usual)) is Fit.NotNow)
        // Free memory still decides between several, and the smallest is tried when none fits it.
        val files = listOf(medium, usual, small)
        assertEquals(Fit.Use(small), Fit.choose(7_600_000_000L, 3_500_000_000L, false, files))
        assertEquals(Fit.Use(small), Fit.choose(7_600_000_000L, gb, false, files))
    }

    @Test fun normalPhonesUseTheChosenModelUnlessItCanNeverFit() {
        val big = Fit.Model("big.litertlm", 3_700_000_000L)
        val files = listOf(big, small)
        assertEquals(Fit.Use(big), Fit.choose(7_200_000_000L, 3_500_000_000L, false, files, big.name))
        assertEquals(Fit.Use(small), Fit.choose(5_200_000_000L, 5 * gb, false, files, big.name))
        assertEquals(Fit.Use(small), Fit.choose(4 * gb, 4 * gb, false, files, big.name))
    }
}
