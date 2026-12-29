package io.github.alandi123.noblexlauncher

/** How much visual work the launcher allows itself. Ordered from cheapest to richest. */
enum class VisualLevel(val label: String) { ESSENTIAL("Esencial"), BALANCED("Equilibrado"), FULL("Completo") }

enum class Entrance { NONE, FADE, STAGGER }

/** Concrete effects allowed right now, derived from the governor level and the user's choices. */
data class VisualBudget(
    val focusScale: Float,
    val focusMs: Long,
    val overshoot: Boolean,
    val shadows: Boolean,
    val glow: Boolean,
    val entrance: Entrance,
    val entranceMs: Long,
    val parallax: Boolean,
    val livingWallpaper: Boolean,
) {
    val animated: Boolean get() = focusMs > 0L

    companion object {
        fun of(level: VisualLevel, look: Appearance): VisualBudget {
            val factor = look.speed.factor
            val animated = factor > 0f
            val base = when (level) {
                VisualLevel.ESSENTIAL -> 90
                VisualLevel.BALANCED -> 140
                VisualLevel.FULL -> 200
            }
            return VisualBudget(
                focusScale = look.zoom.scale,
                focusMs = (base * factor).toLong(),
                overshoot = animated && level == VisualLevel.FULL,
                shadows = level != VisualLevel.ESSENTIAL,
                glow = level == VisualLevel.FULL,
                entrance = when {
                    !animated || level == VisualLevel.ESSENTIAL -> Entrance.NONE
                    level == VisualLevel.BALANCED -> Entrance.FADE
                    else -> Entrance.STAGGER
                },
                entranceMs = (220 * factor).toLong(),
                parallax = animated && look.parallax && level == VisualLevel.FULL,
                livingWallpaper = animated && look.livingWallpaper && level == VisualLevel.FULL,
            )
        }
    }
}

/**
 * Decides the [VisualLevel] from what is actually measured: slow frames, memory pressure and heat.
 *
 * It drops one step after two bad windows in a row and climbs back only after a run of smooth ones.
 * Every drop doubles the run required to climb, so a TV that cannot sustain an effect settles
 * instead of oscillating. Heat and memory are hard caps, even in "Máxima calidad".
 */
class PerformanceGovernor(private val mode: PerformanceMode, start: VisualLevel) {
    private val ceiling = when (mode) {
        PerformanceMode.AUTO, PerformanceMode.QUALITY -> VisualLevel.FULL
        PerformanceMode.BALANCED -> VisualLevel.BALANCED
        PerformanceMode.SAVER -> VisualLevel.ESSENTIAL
    }
    private val floor = when (mode) {
        PerformanceMode.QUALITY -> VisualLevel.BALANCED
        else -> VisualLevel.ESSENTIAL
    }
    private var measured = if (mode == PerformanceMode.QUALITY) VisualLevel.FULL else minOf(start, ceiling)
    private var thermalCap = VisualLevel.FULL
    private var memoryCap = VisualLevel.FULL
    private var badWindows = 0
    private var goodWindows = 0
    private var goodWindowsToClimb = INITIAL_CLIMB

    val level: VisualLevel get() = minOf(measured, thermalCap, memoryCap)
    val limitedByHeat: Boolean get() = thermalCap < measured
    val limitedByMemory: Boolean get() = memoryCap < measured

    /** Feeds one window of rendered frames; returns true when [level] changed. */
    fun onFrames(total: Int, slow: Int): Boolean = changes {
        if (total <= 0) return@changes
        val ratio = slow / total.toFloat()
        when {
            ratio >= BAD_RATIO -> {
                goodWindows = 0
                if (++badWindows >= BAD_WINDOWS_TO_DROP) {
                    badWindows = 0
                    if (measured > floor) {
                        measured = VisualLevel.entries[measured.ordinal - 1]
                        goodWindowsToClimb = (goodWindowsToClimb * 2).coerceAtMost(MAX_CLIMB)
                    }
                }
            }
            ratio <= GOOD_RATIO -> {
                badWindows = 0
                if (++goodWindows >= goodWindowsToClimb) {
                    goodWindows = 0
                    if (measured < ceiling) measured = VisualLevel.entries[measured.ordinal + 1]
                }
            }
            else -> {
                badWindows = 0
                goodWindows = 0
            }
        }
    }

    /** [status] uses the PowerManager.THERMAL_STATUS_* scale: 2 moderate, 3 severe and above. */
    fun onThermal(status: Int): Boolean = changes {
        thermalCap = when {
            status >= 3 -> VisualLevel.ESSENTIAL
            status == 2 -> VisualLevel.BALANCED
            else -> VisualLevel.FULL
        }
    }

    fun onMemory(low: Boolean): Boolean = changes {
        memoryCap = if (low) VisualLevel.ESSENTIAL else VisualLevel.FULL
    }

    private inline fun changes(block: () -> Unit): Boolean {
        val before = level
        block()
        return level != before
    }

    companion object {
        const val BAD_RATIO = 0.25f
        const val GOOD_RATIO = 0.08f
        const val BAD_WINDOWS_TO_DROP = 2
        const val INITIAL_CLIMB = 3
        const val MAX_CLIMB = 48
    }
}
