package io.github.alandi123.noblexlauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualLogicTest {
    @Test
    fun hsvRoundTrip() = listOf(0xFF7CC4F5, 0xFFFF8A9B, 0xFF7FE0B0, 0xFFFFFFFF, 0xFF000000, 0xFF102030).forEach { value ->
        val color = value.toInt()
        val (h, s, v) = AccentExtractor.toHsv(color)
        assertEquals(Integer.toHexString(color), Integer.toHexString(AccentExtractor.fromHsv(h, s, v)))
    }

    @Test
    fun accentFollowsTheDominantHueAndStaysReadable() {
        val pixels = IntArray(100) { if (it < 70) 0xFF104080.toInt() else 0xFF802010.toInt() }
        val accent = AccentExtractor.pick(pixels)
        assertNotNull(accent)
        assertEquals(220f, AccentExtractor.toHsv(accent!!).first, 6f)
        assertEquals(0xFF182425.toInt(), AccentExtractor.inkOn(accent))
        assertNull(AccentExtractor.pick(IntArray(50) { 0xFF444444.toInt() }))
        assertNull(AccentExtractor.pick(IntArray(0)))
    }

    @Test
    fun everyAccentHasDarkInk() = AccentChoice.entries.forEach { assertTrue(it.name, AccentExtractor.brightness(it.color) > 0.6f) }

    @Test
    fun searchIgnoresAccentsAndRanksPrefixesFirst() {
        val labels = listOf("Mis Películas", "YouTube", "Películas", "Superpeliculas", "Netflix")
        assertEquals(listOf("Películas", "Mis Películas", "Superpeliculas"), LauncherLogic.search("PELI", labels) { it })
        assertEquals(emptyList<String>(), LauncherLogic.search("  ", labels) { it })
    }

    @Test
    fun coverCropFillsTheScreenWithoutEnlarging() {
        val classic = LauncherLogic.coverCrop(4000, 3000, 1920, 1080)
        assertEquals(listOf(4000, 2250, 1920, 1080), listOf(classic.width, classic.height, classic.outWidth, classic.outHeight))
        val portrait = LauncherLogic.coverCrop(1080, 2400, 1920, 1080)
        assertEquals(listOf(1080, 607, 1080, 607), listOf(portrait.width, portrait.height, portrait.outWidth, portrait.outHeight))
        val panorama = LauncherLogic.coverCrop(8000, 1080, 1920, 1080)
        assertEquals(listOf(3040, 1920, 1080), listOf(panorama.x, panorama.outWidth, panorama.outHeight))
        assertEquals(1, LauncherLogic.coverCrop(1, 1, 1920, 1080).height)
    }

    @Test
    fun nightDimOnlyAppliesAtNightAndIsBounded() {
        assertEquals(10, LauncherLogic.effectiveDim(10, true, 12))
        assertEquals(40, LauncherLogic.effectiveDim(10, true, 23))
        assertEquals(40, LauncherLogic.effectiveDim(10, true, 6))
        assertEquals(10, LauncherLogic.effectiveDim(10, false, 23))
        assertEquals(80, LauncherLogic.effectiveDim(70, true, 0))
    }

    @Test
    fun greetingByHour() {
        assertEquals("Buenos días", LauncherLogic.greeting(8))
        assertEquals("Buenas tardes", LauncherLogic.greeting(15))
        assertEquals("Buenas noches", LauncherLogic.greeting(2))
    }
}
