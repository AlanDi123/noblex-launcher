package io.github.alandi123.noblexlauncher

/** Picks a readable accent from wallpaper pixels. Pure Kotlin so it can be unit tested. */
object AccentExtractor {
    private const val HUE_BINS = 24
    private const val MIN_SATURATION = 0.12f
    private const val MIN_VALUE = 0.10f

    /** Returns a light, softly saturated color of the dominant hue, or null for a practically grey image. */
    fun pick(pixels: IntArray): Int? {
        if (pixels.isEmpty()) return null
        val weights = FloatArray(HUE_BINS)
        val hues = FloatArray(HUE_BINS)
        pixels.forEach { pixel ->
            val (hue, saturation, value) = toHsv(pixel)
            if (saturation < MIN_SATURATION || value < MIN_VALUE) return@forEach
            val bin = (hue / 360f * HUE_BINS).toInt().coerceIn(0, HUE_BINS - 1)
            val weight = saturation * value
            weights[bin] += weight
            hues[bin] += hue * weight
        }
        val best = weights.indices.maxByOrNull { weights[it] } ?: return null
        if (weights[best] / pixels.size < 0.005f) return null
        return fromHsv(hues[best] / weights[best], 0.38f, 0.96f)
    }

    /** Dark text on light surfaces and the opposite, using perceived brightness. */
    fun inkOn(color: Int): Int = if (brightness(color) >= 0.5f) 0xFF182425.toInt() else 0xFFFFFFFF.toInt()

    fun brightness(color: Int): Float =
        (0.299f * (color shr 16 and 0xFF) + 0.587f * (color shr 8 and 0xFF) + 0.114f * (color and 0xFF)) / 255f

    fun toHsv(color: Int): Triple<Float, Float, Float> {
        val r = (color shr 16 and 0xFF) / 255f
        val g = (color shr 8 and 0xFF) / 255f
        val b = (color and 0xFF) / 255f
        val max = maxOf(r, g, b)
        val delta = max - minOf(r, g, b)
        val hue = when {
            delta == 0f -> 0f
            max == r -> 60f * (((g - b) / delta + 6f) % 6f)
            max == g -> 60f * ((b - r) / delta + 2f)
            else -> 60f * ((r - g) / delta + 4f)
        }
        return Triple(hue, if (max == 0f) 0f else delta / max, max)
    }

    fun fromHsv(hue: Float, saturation: Float, value: Float): Int {
        fun channel(n: Int): Int {
            val k = (n + hue / 60f) % 6f
            return ((value - value * saturation * minOf(k, 4f - k, 1f).coerceAtLeast(0f)) * 255f + 0.5f).toInt()
        }
        return (0xFF shl 24) or (channel(5) shl 16) or (channel(3) shl 8) or channel(1)
    }
}
