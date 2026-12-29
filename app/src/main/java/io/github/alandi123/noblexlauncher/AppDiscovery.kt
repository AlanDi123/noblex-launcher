package io.github.alandi123.noblexlauncher

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.content.res.Resources
import android.graphics.drawable.Drawable
import android.util.DisplayMetrics

class AppDiscovery(private val context: Context) {
    private var known = emptyMap<String, LaunchableApp>()

    /**
     * Labels, icons and banners are only read for new or updated apps: coming back to HOME reuses the
     * rest, which is most of the work. Unchanged apps keep the same instance.
     *
     * Safe to call from a background thread. Prefers the TV (leanback) entry of each package. */
    fun discover(): List<LaunchableApp> {
        val packageManager = context.packageManager
        val seen = HashSet<String>()
        val results = LinkedHashMap<String, LaunchableApp>()
        listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER).forEach { category ->
            val query = Intent(Intent.ACTION_MAIN).addCategory(category)
            val activities: List<ResolveInfo> = packageManager.queryIntentActivities(query, 0)
            activities.forEach { result ->
                val info = result.activityInfo
                if (info.packageName == context.packageName || !seen.add(info.packageName)) return@forEach
                // Android moves an app to a new directory on every install or update.
                val key = "${info.packageName}/${info.name}@${info.applicationInfo?.sourceDir}"
                results[key] = known[key] ?: LaunchableApp(
                    packageName = info.packageName,
                    activityName = info.name,
                    label = result.loadLabel(packageManager).toString(),
                    icon = sharpIcon(result, packageManager),
                    system = (info.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM != 0,
                    banner = if (category == Intent.CATEGORY_LEANBACK_LAUNCHER) info.loadBanner(packageManager) else null,
                )
            }
        }
        known = results
        return results.values.sortedBy { it.label.lowercase() }
    }

    /** Cards show icons about twice their usual size, so the densest version the app ships is requested. */
    private fun sharpIcon(result: ResolveInfo, packageManager: PackageManager): Drawable {
        val resource = result.iconResource
        val application = result.activityInfo.applicationInfo
        if (resource != 0 && application != null) {
            try {
                packageManager.getResourcesForApplication(application)
                    .getDrawableForDensity(resource, DisplayMetrics.DENSITY_XXXHIGH, null)?.let { return it }
            } catch (_: PackageManager.NameNotFoundException) {
            } catch (_: Resources.NotFoundException) {
            }
        }
        return result.loadIcon(packageManager)
    }
}
