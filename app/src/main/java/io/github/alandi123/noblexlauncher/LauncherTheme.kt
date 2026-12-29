package io.github.alandi123.noblexlauncher

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable

/** Colors and shapes for one accent and corner style. Drawables are built in code so they can be recolored. */
class LauncherTheme(private val context: Context, val accent: Int, private val corners: CornerStyle) {
    /** Text and icon color on top of a focused (accent-filled) surface. */
    val ink: Int = AccentExtractor.inkOn(accent)
    val softInk: Int = withAlpha(ink, 0xC8)

    fun card(): Drawable = states(
        focused = shape(blend(0xFF182426.toInt(), accent, 0.16f), corners.cardDp, 3, accent, alpha = 0xEB),
        selected = null,
        normal = shape(0xFF182224.toInt(), corners.cardDp, 1, OUTLINE, alpha = 0x80),
    )

    fun tile(): Drawable = shape(Color.WHITE, (corners.cardDp - 6).coerceAtLeast(2), alpha = 0x26)

    fun chip(): Drawable = states(
        focused = shape(accent, corners.controlDp),
        selected = shape(blend(0xFF243233.toInt(), accent, 0.22f), corners.controlDp, 1, withAlpha(accent, 0xB0), alpha = 0xC8),
        normal = shape(0xFF212B2D.toInt(), corners.controlDp, 1, OUTLINE, alpha = 0x66),
    )

    fun panelItem(): Drawable = states(
        focused = shape(accent, corners.cardDp.coerceAtMost(18)),
        selected = null,
        normal = shape(Color.WHITE, corners.cardDp.coerceAtMost(18), alpha = 0x1C),
    )

    fun field(): Drawable = states(
        focused = shape(Color.WHITE, 12, 3, accent, alpha = 0x33),
        selected = null,
        normal = shape(Color.WHITE, 12, 1, OUTLINE, alpha = 0x26),
    )

    fun panel(side: Boolean): Drawable = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(withAlpha(blend(PANEL, accent, 0.07f), 0xFF), withAlpha(PANEL, 0xFF)),
    ).apply {
        val radius = dp(if (corners == CornerStyle.SQUARE) 4 else 24).toFloat()
        cornerRadii = if (side) {
            floatArrayOf(radius, radius, 0f, 0f, 0f, 0f, radius, radius)
        } else {
            FloatArray(8) { radius }
        }
        setStroke(dp(1), withAlpha(accent, 0x40))
    }

    private fun shape(color: Int, radiusDp: Int, strokeDp: Int = 0, stroke: Int = 0, alpha: Int = 0xFF) =
        GradientDrawable().apply {
            setColor(withAlpha(color, alpha))
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeDp > 0) setStroke(dp(strokeDp), stroke)
        }

    private fun states(focused: Drawable, selected: Drawable?, normal: Drawable) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), focused)
        selected?.let { addState(intArrayOf(android.R.attr.state_selected), it) }
        addState(intArrayOf(), normal)
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()

    companion object {
        private const val OUTLINE = 0x557C8988
        private const val PANEL = 0xFF10191B.toInt()

        fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha shl 24)

        fun blend(from: Int, to: Int, amount: Float): Int {
            fun mix(shift: Int): Int {
                val a = from shr shift and 0xFF
                val b = to shr shift and 0xFF
                return (a + (b - a) * amount).toInt() shl shift
            }
            return (0xFF shl 24) or mix(16) or mix(8) or mix(0)
        }
    }
}
