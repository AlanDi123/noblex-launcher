package io.github.alandi123.noblexlauncher

import android.app.Activity
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.view.Display
import kotlin.math.roundToInt

/** Public-API view of what the panel and the video decoders really support. Nothing here is guessed. */
object DisplayModes {
    class Option(val key: String, val label: String, val id: Int)

    @Suppress("DEPRECATION")
    private fun display(activity: Activity): Display = activity.windowManager.defaultDisplay

    fun frameIntervalNanos(activity: Activity): Long {
        val rate = display(activity).refreshRate.takeIf { it >= 20f } ?: 60f
        return (1_000_000_000.0 / rate).toLong()
    }

    /** Modes Android lets applications request, best first. */
    fun options(activity: Activity): List<Option> = display(activity).supportedModes
        .sortedWith(compareByDescending<Display.Mode> { it.physicalWidth * it.physicalHeight }.thenByDescending { it.refreshRate })
        .map { Option(keyOf(it), describe(it), it.modeId) }
        .distinctBy(Option::key)

    fun current(activity: Activity): String = describe(display(activity).mode)

    /** Asks for the saved mode only while the launcher window is visible; an unknown mode means "no preference". */
    fun apply(activity: Activity, key: String?) {
        val id = key?.let { wanted -> options(activity).firstOrNull { it.key == wanted }?.id } ?: 0
        val attributes = activity.window.attributes
        if (attributes.preferredDisplayModeId == id) return
        attributes.preferredDisplayModeId = id
        activity.window.attributes = attributes
    }

    fun hdr(activity: Activity): String {
        val types = display(activity).hdrCapabilities?.supportedHdrTypes ?: IntArray(0)
        return types.toList().mapNotNull {
            when (it) {
                Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> "Dolby Vision"
                Display.HdrCapabilities.HDR_TYPE_HDR10 -> "HDR10"
                Display.HdrCapabilities.HDR_TYPE_HLG -> "HLG"
                HDR10_PLUS -> "HDR10+"
                else -> null
            }
        }.ifEmpty { listOf("no informado") }.joinToString(", ")
    }

    /** Largest standard size each hardware decoder accepts. Slow on some firmwares: call off the main thread. */
    fun decoders(): List<String> {
        val codecs = try {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder && isHardware(it) }
        } catch (_: RuntimeException) {
            return emptyList()
        }
        return FORMATS.map { (mime, name) ->
            val best = codecs.mapNotNull { codec ->
                try {
                    if (codec.supportedTypes.none { it.equals(mime, ignoreCase = true) }) return@mapNotNull null
                    val video = codec.getCapabilitiesForType(mime).videoCapabilities ?: return@mapNotNull null
                    SIZES.firstOrNull { (width, height, _) -> video.isSizeSupported(width, height) }?.let { size ->
                        size to video.getSupportedFrameRatesFor(size.first, size.second).upper.roundToInt()
                    }
                } catch (_: IllegalArgumentException) {
                    null
                }
            }.maxWithOrNull(compareBy({ it.first.first }, { it.second }))
            if (best == null) "$name: sin decodificador por hardware" else "$name: ${best.first.third}, hasta ${best.second} fps"
        }
    }

    private fun isHardware(codec: MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            codec.isHardwareAccelerated
        } else {
            !codec.name.startsWith("OMX.google.", ignoreCase = true) && !codec.name.startsWith("c2.android.", ignoreCase = true)
        }

    private fun keyOf(mode: Display.Mode) = "${mode.physicalWidth}x${mode.physicalHeight}@${(mode.refreshRate * 1000).roundToInt()}"

    private fun describe(mode: Display.Mode): String {
        val rate = (mode.refreshRate * 100).roundToInt() / 100.0
        return "${mode.physicalWidth}×${mode.physicalHeight} a ${if (rate % 1.0 == 0.0) rate.toInt().toString() else rate.toString()} Hz"
    }

    private const val HDR10_PLUS = 4
    private val SIZES = listOf(
        Triple(3840, 2160, "4K"), Triple(2560, 1440, "1440p"), Triple(1920, 1080, "1080p"), Triple(1280, 720, "720p"),
    )
    private val FORMATS = listOf(
        MediaFormat.MIMETYPE_VIDEO_AVC to "H.264",
        MediaFormat.MIMETYPE_VIDEO_HEVC to "H.265 / HEVC",
        MediaFormat.MIMETYPE_VIDEO_VP9 to "VP9",
        "video/av01" to "AV1",
    )
}
