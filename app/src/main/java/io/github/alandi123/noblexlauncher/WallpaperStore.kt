package io.github.alandi123.noblexlauncher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.media.ExifInterface
import android.net.Uri
import java.io.File
import java.io.IOException

/** Loads and stores wallpapers cropped to the exact screen size. Every method here belongs off the main thread. */
class WallpaperStore(private val context: Context) {
    class Loaded(val bitmap: Bitmap, val accent: Int?)

    val userFile: File get() = File(File(context.filesDir, "wallpapers"), "user-wallpaper.jpg")

    /** Uses the custom image when it is readable, otherwise the chosen [scene]. Null only when memory runs out. */
    fun load(customPath: String?, scene: Scene, width: Int, height: Int, gpuBitmap: Boolean): Loaded? = try {
        val custom = customPath?.let(::File)?.takeIf(File::isFile)?.let { file ->
            decode(width, height) { BitmapFactory.decodeFile(file.absolutePath, it) }
        }
        val bitmap = custom
            ?: if (scene == Scene.MOUNTAINS) {
                decode(width, height) { BitmapFactory.decodeResource(context.resources, R.drawable.wallpaper, it) }
            } else {
                SceneRenderer.render(scene, width, height)
            }
        bitmap?.let {
            val fitted = cover(it, width, height)
            val accent = accentOf(fitted)
            Loaded(if (gpuBitmap) toGpu(fitted) else fitted, accent)
        }
    } catch (_: OutOfMemoryError) {
        null
    }

    fun save(uri: Uri, width: Int, height: Int): File {
        val decoded = decode(width, height) { options ->
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        } ?: throw IOException("El archivo seleccionado no es una imagen válida.")
        val bitmap = cover(upright(decoded, uri), width, height)
        val target = userFile
        val temp = File(target.parentFile!!.apply { mkdirs() }, "user-wallpaper.tmp")
        val saved = try {
            temp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }
        } finally {
            bitmap.recycle()
        }
        if (!saved || !temp.renameTo(target)) {
            temp.delete()
            throw IOException("No se pudo guardar la imagen seleccionada.")
        }
        return target
    }

    private fun decode(width: Int, height: Int, source: (BitmapFactory.Options) -> Bitmap?): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        source(bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        // The short side is compared both ways because a phone photo may still have to be rotated.
        val shortest = minOf(width, height)
        val longest = maxOf(width, height)
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= shortest &&
            maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= longest
        ) sample *= 2
        return source(BitmapFactory.Options().apply { inSampleSize = sample; inScaled = false })
    }

    /** Phone cameras store the rotation as metadata that BitmapFactory ignores. */
    private fun upright(bitmap: Bitmap, uri: Uri): Bitmap {
        val degrees = try {
            context.contentResolver.openInputStream(uri)?.use {
                when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        } catch (_: IOException) {
            0f
        }
        if (degrees == 0f) return bitmap
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees) }, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }

    private fun cover(bitmap: Bitmap, width: Int, height: Int): Bitmap {
        if (bitmap.width == width && bitmap.height == height) return bitmap
        val crop = LauncherLogic.coverCrop(bitmap.width, bitmap.height, width, height)
        val result = Bitmap.createBitmap(crop.outWidth, crop.outHeight, Bitmap.Config.ARGB_8888)
        Canvas(result).drawBitmap(
            bitmap,
            Rect(crop.x, crop.y, crop.x + crop.width, crop.y + crop.height),
            Rect(0, 0, crop.outWidth, crop.outHeight),
            Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG),
        )
        bitmap.recycle()
        return result
    }

    /** Keeps only the GPU texture; otherwise every wallpaper pixel lives twice (process memory and GPU). */
    private fun toGpu(bitmap: Bitmap): Bitmap {
        val texture = bitmap.copy(Bitmap.Config.HARDWARE, false) ?: return bitmap
        bitmap.recycle()
        return texture
    }

    private fun accentOf(bitmap: Bitmap): Int? {
        val pixels = IntArray(SAMPLE_COLUMNS * SAMPLE_ROWS)
        for (row in 0 until SAMPLE_ROWS) for (column in 0 until SAMPLE_COLUMNS) {
            pixels[row * SAMPLE_COLUMNS + column] = bitmap.getPixel(
                (column * 2 + 1) * bitmap.width / (SAMPLE_COLUMNS * 2),
                (row * 2 + 1) * bitmap.height / (SAMPLE_ROWS * 2),
            )
        }
        return AccentExtractor.pick(pixels)
    }

    companion object {
        private const val QUALITY = 94
        private const val SAMPLE_COLUMNS = 48
        private const val SAMPLE_ROWS = 27
    }
}
