package io.github.alandi123.noblexlauncher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import java.util.Random
import kotlin.math.sin

/**
 * Paints the generated wallpapers. Each one is rendered a single time at the real screen size and then
 * reused as a texture, so showing it costs exactly the same as showing a photo.
 */
object SceneRenderer {
    private class Glow(val x: Float, val y: Float, val radius: Float, val color: Int)

    fun render(scene: Scene, width: Int, height: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val w = width.toFloat()
        val h = height.toFloat()
        when (scene) {
            Scene.MOUNTAINS -> canvas.drawColor(Color.rgb(16, 23, 25)) // Bundled photo; never generated.
            Scene.AURORA -> {
                sky(canvas, w, h, 0xFF050B18, 0xFF0B2230, 0xFF12343A)
                stars(canvas, w, h, 160, 0.6f, 11)
                glows(
                    canvas, w, h,
                    Glow(0.22f, 0.34f, 0.42f, 0x7033E0A1), Glow(0.52f, 0.24f, 0.46f, 0x5C2BC4C9),
                    Glow(0.80f, 0.36f, 0.38f, 0x5A7A6BFF), Glow(0.40f, 0.50f, 0.30f, 0x3840F0B0),
                )
                ridge(canvas, w, h, 0.80f, 0.060f, 2.1f, 0xFF08171C)
                ridge(canvas, w, h, 0.88f, 0.045f, 3.4f, 0xFF050E12)
            }
            Scene.OCEAN -> {
                sky(canvas, w, h, 0xFF06283D, 0xFF0A4A63, 0xFF04161F)
                glows(
                    canvas, w, h,
                    Glow(0.70f, 0.05f, 0.55f, 0x667FE3F0), Glow(0.25f, 0.42f, 0.45f, 0x402A9FC4),
                    Glow(0.90f, 0.75f, 0.40f, 0x38138A8A),
                )
                ridge(canvas, w, h, 0.62f, 0.030f, 1.3f, 0x4D0E5B78)
                ridge(canvas, w, h, 0.74f, 0.035f, 1.9f, 0x66083F57)
                ridge(canvas, w, h, 0.86f, 0.030f, 2.6f, 0x99042635)
            }
            Scene.SUNSET -> {
                sky(canvas, w, h, 0xFF2B1B3D, 0xFFB4513F, 0xFFF0A35A)
                glows(canvas, w, h, Glow(0.68f, 0.62f, 0.34f, 0xB3FFD98A.toInt()), Glow(0.68f, 0.62f, 0.62f, 0x59FF8A5C))
                ridge(canvas, w, h, 0.68f, 0.070f, 1.7f, 0xFF6A3140)
                ridge(canvas, w, h, 0.78f, 0.060f, 2.7f, 0xFF3D1F31)
                ridge(canvas, w, h, 0.89f, 0.045f, 3.9f, 0xFF1D1120)
            }
            Scene.NEBULA -> {
                sky(canvas, w, h, 0xFF0B0820, 0xFF170F36, 0xFF0A0818)
                glows(
                    canvas, w, h,
                    Glow(0.30f, 0.35f, 0.45f, 0x739A4DFF), Glow(0.62f, 0.30f, 0.40f, 0x66E0489E),
                    Glow(0.80f, 0.62f, 0.42f, 0x593B62FF), Glow(0.46f, 0.55f, 0.24f, 0x40FFB08A),
                )
                stars(canvas, w, h, 320, 1f, 7)
            }
            Scene.MIDNIGHT -> {
                sky(canvas, w, h, 0xFF05080D, 0xFF0A1019, 0xFF10192A)
                glows(canvas, w, h, Glow(0.78f, 0.22f, 0.30f, 0x3090A8D8))
                stars(canvas, w, h, 120, 1f, 23)
            }
        }
        return bitmap
    }

    private fun sky(canvas: Canvas, w: Float, h: Float, vararg colors: Long) {
        val paint = Paint(Paint.DITHER_FLAG).apply {
            shader = LinearGradient(0f, 0f, 0f, h, IntArray(colors.size) { colors[it].toInt() }, null, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, w, h, paint)
    }

    private fun glows(canvas: Canvas, w: Float, h: Float, vararg glows: Glow) {
        val paint = Paint(Paint.DITHER_FLAG)
        glows.forEach { glow ->
            // The middle stop softens the falloff; a plain two-stop radial shows a visible edge on a TV.
            val alpha = glow.color ushr 24
            paint.shader = RadialGradient(
                glow.x * w, glow.y * h, glow.radius * w,
                intArrayOf(glow.color, LauncherTheme.withAlpha(glow.color, alpha * 2 / 5), LauncherTheme.withAlpha(glow.color, 0)),
                floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, w, h, paint)
        }
    }

    private fun stars(canvas: Canvas, w: Float, h: Float, count: Int, depth: Float, seed: Long) {
        val random = Random(seed)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        repeat(count) {
            paint.color = Color.argb(60 + random.nextInt(170), 235, 240, 255)
            canvas.drawCircle(random.nextFloat() * w, random.nextFloat() * h * depth, h / 1080f * (0.6f + random.nextFloat() * 1.3f), paint)
        }
    }

    private fun ridge(canvas: Canvas, w: Float, h: Float, base: Float, amplitude: Float, frequency: Float, color: Long) {
        val path = Path().apply { moveTo(0f, h) }
        val steps = 160
        for (step in 0..steps) {
            val t = step / steps.toFloat()
            val wave = sin(t * frequency * 6.283f + frequency) * 0.6f + sin(t * frequency * 15.1f + base * 9f) * 0.25f
            path.lineTo(t * w, h * (base - amplitude * wave))
        }
        path.lineTo(w, h)
        path.close()
        canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color.toInt() })
    }
}
