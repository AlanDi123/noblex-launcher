package io.github.alandi123.noblexlauncher

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Quiet clock shown after inactivity. It moves once a minute, which avoids burn-in at practically no cost. */
class IdleScreen(context: Context) : FrameLayout(context) {
    private val clock = label(96f, Color.WHITE, Typeface.create("sans-serif-thin", Typeface.NORMAL))
    private val date = label(22f, Color.rgb(214, 224, 222), Typeface.DEFAULT)
    private val block = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(clock)
        addView(date)
    }
    private var step = 0

    init {
        setBackgroundColor(Color.argb(190, 0, 0, 0))
        visibility = View.GONE
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(block, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    fun render(time: String, day: String) {
        clock.text = time
        date.text = day
    }

    /** Walks through fixed spots so no pixel shows the clock for more than a minute at a time. */
    fun drift(durationMs: Long) {
        val (x, y) = SPOTS[step++ % SPOTS.size]
        post {
            val targetX = (width - block.width) * x
            val targetY = (height - block.height) * y
            if (durationMs > 0L && block.x != 0f) {
                block.animate().x(targetX).y(targetY).setDuration(durationMs)
            } else {
                block.x = targetX
                block.y = targetY
            }
        }
    }

    private fun label(size: Float, color: Int, face: Typeface) = TextView(context).apply {
        textSize = size
        setTextColor(color)
        typeface = face
        gravity = Gravity.START
        includeFontPadding = false
    }

    private companion object {
        val SPOTS = listOf(0.12f to 0.24f, 0.80f to 0.62f, 0.50f to 0.36f, 0.16f to 0.74f, 0.84f to 0.18f, 0.46f to 0.80f)
    }
}
