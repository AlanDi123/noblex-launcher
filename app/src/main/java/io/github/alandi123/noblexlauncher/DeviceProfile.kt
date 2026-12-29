package io.github.alandi123.noblexlauncher

import android.app.ActivityManager
import android.content.Context
import java.io.File

/** Fixed hardware limits read once from public, permission-free sources. Unknown values stay null or 0. */
class DeviceProfile(val cores: Int, val maxFrequencyMhz: Int?, val totalRamMb: Long, val lowRam: Boolean) {
    /** Conservative starting point; [PerformanceGovernor] then adjusts it with real measurements. */
    fun startLevel(): VisualLevel = when {
        cores <= 2 || (totalRamMb in 1 until 1024) || (maxFrequencyMhz != null && maxFrequencyMhz < 1000) -> VisualLevel.ESSENTIAL
        lowRam || totalRamMb < 2048 || cores <= 4 -> VisualLevel.BALANCED
        else -> VisualLevel.FULL
    }

    companion object {
        fun read(context: Context): DeviceProfile {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val cores = Runtime.getRuntime().availableProcessors()
            return DeviceProfile(
                cores = cores,
                maxFrequencyMhz = maxFrequencyMhz(cores),
                totalRamMb = memory(manager)?.totalMem?.div(BYTES_PER_MB) ?: 0L,
                lowRam = manager?.isLowRamDevice ?: false,
            )
        }

        fun memory(context: Context): ActivityManager.MemoryInfo? =
            memory(context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)

        private fun memory(manager: ActivityManager?): ActivityManager.MemoryInfo? =
            manager?.let { ActivityManager.MemoryInfo().also(it::getMemoryInfo) }

        /** Some firmwares hide cpufreq from applications; then the value is simply unknown. */
        private fun maxFrequencyMhz(cores: Int): Int? = (0 until cores).mapNotNull { core ->
            try {
                File("/sys/devices/system/cpu/cpu$core/cpufreq/cpuinfo_max_freq").readText().trim().toInt() / 1000
            } catch (_: Exception) {
                null
            }
        }.maxOrNull()

        const val BYTES_PER_MB = 1024L * 1024L
    }
}
