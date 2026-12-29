package io.github.alandi123.noblexlauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PerformanceGovernorTest {
    private fun PerformanceGovernor.feed(windows: Int, slow: Int) = repeat(windows) { onFrames(60, slow) }

    @Test
    fun startsFromTheHardwareProfile() {
        // The reference TV: quad core, 1.38 GB, low-RAM build.
        assertEquals(VisualLevel.BALANCED, DeviceProfile(4, null, 1413, true).startLevel())
        assertEquals(VisualLevel.ESSENTIAL, DeviceProfile(2, 1200, 1413, true).startLevel())
        assertEquals(VisualLevel.ESSENTIAL, DeviceProfile(4, 1200, 900, true).startLevel())
        assertEquals(VisualLevel.FULL, DeviceProfile(8, 2200, 3900, false).startLevel())
    }

    @Test
    fun climbsWhenSmoothAndDropsOnlyAfterRepeatedJank() {
        val governor = PerformanceGovernor(PerformanceMode.AUTO, VisualLevel.BALANCED)
        governor.feed(PerformanceGovernor.INITIAL_CLIMB, 0)
        assertEquals(VisualLevel.FULL, governor.level)
        governor.feed(1, 40)
        assertEquals("one bad window is only a hiccup", VisualLevel.FULL, governor.level)
        governor.feed(1, 40)
        assertEquals(VisualLevel.BALANCED, governor.level)
    }

    @Test
    fun eachDropMakesClimbingHarderSoItSettles() {
        val governor = PerformanceGovernor(PerformanceMode.AUTO, VisualLevel.FULL)
        governor.feed(2, 40)
        governor.feed(PerformanceGovernor.INITIAL_CLIMB, 0)
        assertEquals(VisualLevel.BALANCED, governor.level)
        governor.feed(PerformanceGovernor.INITIAL_CLIMB, 0)
        assertEquals(VisualLevel.FULL, governor.level)
    }

    @Test
    fun heatAndMemoryAlwaysWinAndRecover() {
        val governor = PerformanceGovernor(PerformanceMode.QUALITY, VisualLevel.BALANCED)
        assertEquals(VisualLevel.FULL, governor.level)
        assertTrue(governor.onThermal(2))
        assertEquals(VisualLevel.BALANCED, governor.level)
        assertTrue(governor.onThermal(4))
        assertEquals(VisualLevel.ESSENTIAL, governor.level)
        assertTrue(governor.limitedByHeat)
        assertTrue(governor.onThermal(0))
        assertEquals(VisualLevel.FULL, governor.level)
        governor.onMemory(true)
        assertEquals(VisualLevel.ESSENTIAL, governor.level)
        assertTrue(governor.limitedByMemory)
    }

    @Test
    fun modesRespectTheirLimits() {
        val saver = PerformanceGovernor(PerformanceMode.SAVER, VisualLevel.FULL).apply { feed(200, 0) }
        assertEquals(VisualLevel.ESSENTIAL, saver.level)
        val balanced = PerformanceGovernor(PerformanceMode.BALANCED, VisualLevel.FULL).apply { feed(200, 0) }
        assertEquals(VisualLevel.BALANCED, balanced.level)
        val quality = PerformanceGovernor(PerformanceMode.QUALITY, VisualLevel.FULL).apply { feed(200, 60) }
        assertEquals(VisualLevel.BALANCED, quality.level)
        assertFalse(quality.onFrames(0, 0))
    }

    @Test
    fun budgetFollowsLevelAndUserChoices() {
        val look = Appearance(livingWallpaper = true)
        val full = VisualBudget.of(VisualLevel.FULL, look)
        assertTrue(full.parallax && full.livingWallpaper && full.glow)
        assertEquals(Entrance.STAGGER, full.entrance)
        val essential = VisualBudget.of(VisualLevel.ESSENTIAL, look)
        assertFalse(essential.parallax || essential.livingWallpaper || essential.shadows)
        assertEquals(Entrance.NONE, essential.entrance)
        val still = VisualBudget.of(VisualLevel.FULL, look.copy(speed = AnimationSpeed.OFF))
        assertFalse(still.animated || still.overshoot || still.parallax || still.livingWallpaper)
        assertEquals(Entrance.NONE, still.entrance)
    }
}
