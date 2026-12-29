package io.github.alandi123.noblexlauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceTest {
    @Test
    fun everyOptionSurvivesStorageAndBackup() {
        val custom = Appearance(
            AccentChoice.VIOLET, CardSize.LARGE, CornerStyle.ROUND, HomeLayout.GRID, FocusZoom.WIDE, AnimationSpeed.FAST,
            PerformanceMode.SAVER, Scene.NEBULA, IdleDelay.FIVE, showLabels = false, showHints = false, showStatus = false,
            showDate = false, clock24 = false, greeting = false, parallax = false, livingWallpaper = true, nightDim = true,
            numberKeys = false, userName = "Alan",
        )
        assertEquals(custom, Appearance.fromEntries(custom.toEntries()))
        val json = PreferencesBackup.encode(custom.toEntries(), "p", "v", 1L, null)
        val restored = PreferencesBackup.decode(json, LauncherPreferences.Companion::isBackedUpKey)
        assertEquals(custom, Appearance.fromEntries(restored.entries))
    }

    @Test
    fun missingUnknownOrWronglyTypedValuesFallBackToDefaults() {
        assertEquals(Appearance(), Appearance.fromEntries(emptyMap<String, Any>()))
        val damaged = Appearance().toEntries().mapValues { (_, value) -> if (value is Int) "x" else 7 }
        assertEquals(Appearance(), Appearance.fromEntries(damaged))
    }

    @Test
    fun presetsKeepPersonalChoices() {
        val mine = Appearance(userName = "Alan", clock24 = false, idle = IdleDelay.TEN, performance = PerformanceMode.SAVER, nightDim = true)
        StylePreset.entries.forEach { preset ->
            val result = preset.applyTo(mine)
            assertEquals("Alan", result.userName)
            assertEquals(false, result.clock24)
            assertEquals(IdleDelay.TEN, result.idle)
            assertEquals(PerformanceMode.SAVER, result.performance)
            assertTrue(result.nightDim)
        }
    }

    @Test
    fun artworkKeepsBannerProportions() = CardSize.entries.forEach {
        assertEquals(16f / 9f, (it.widthDp - 20) / it.artworkDp.toFloat(), 0.02f)
    }

    @Test
    fun namesAreCleaned() {
        assertEquals("Ana María", Appearance.cleanName("  Ana \n  María "))
        assertEquals(Appearance.MAX_NAME_LENGTH, Appearance.cleanName("x".repeat(90)).length)
    }
}
