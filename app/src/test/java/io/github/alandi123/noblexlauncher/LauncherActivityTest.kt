package io.github.alandi123.noblexlauncher

import android.app.Dialog
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/** Runs the real home screen on the reference TV's configuration: Android 11, 1920×1080 at 320 dpi. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30], qualifiers = "es-rAR-w960dp-h540dp-land-television-xhdpi", application = android.app.Application::class)
class LauncherActivityTest {
    private lateinit var controller: ActivityController<TestLauncherActivity>
    private lateinit var activity: TestLauncherActivity
    private val preferences by lazy { LauncherPreferences(RuntimeEnvironment.getApplication()) }

    /** WorkManager is irrelevant here and needs a real process to start. */
    class TestLauncherActivity : LauncherActivity() {
        override fun scheduleUpdates() = Unit
    }

    @Before
    fun installApps() {
        // A TV is driven by a remote; in touch mode nothing would take focus.
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        val packages = shadowOf(RuntimeEnvironment.getApplication().packageManager)
        NAMES.forEachIndexed { index, name ->
            val info = ResolveInfo().apply {
                activityInfo = ActivityInfo().apply {
                    packageName = "app.test.n$index"
                    this.name = "Main"
                    applicationInfo = ApplicationInfo().apply { packageName = "app.test.n$index"; sourceDir = "/data/app/$index" }
                }
                nonLocalizedLabel = name
            }
            @Suppress("DEPRECATION")
            packages.addResolveInfoForIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), info)
            packages.addActivityIcon(ComponentName("app.test.n$index", "Main"), artwork(index))
            val component = ComponentName("app.test.n$index", "Main")
            packages.addActivityIfNotPresent(component)
            packages.addIntentFilterForActivity(
                component, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) },
            )
        }
        preferences.setIntroSeen(true)
    }

    private fun artwork(index: Int) = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(Color.HSVToColor(floatArrayOf(index * 47f % 360, 0.7f, 0.9f)), Color.HSVToColor(floatArrayOf(index * 47f % 360, 0.8f, 0.5f))),
    ).apply { setSize(192, 192); cornerRadius = 40f }

    private fun launch() {
        controller = Robolectric.buildActivity(TestLauncherActivity::class.java).setup()
        activity = controller.get()
        settle()
    }

    private fun settle() {
        repeat(20) {
            Thread.sleep(25)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(120))
        }
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(800))

    private fun press(key: Int) {
        activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
        activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
        idle()
    }

    private val content: ViewGroup get() = activity.findViewById(android.R.id.content)

    private fun views(root: View): List<View> =
        listOf(root) + ((root as? ViewGroup)?.let { group -> (0 until group.childCount).flatMap { views(group.getChildAt(it)) } } ?: emptyList())

    private fun dialog(): Dialog = ShadowDialog.getLatestDialog()

    private fun title(): String = views(dialog().window!!.decorView).filterIsInstance<TextView>().first().text.toString()

    private fun row(text: String): View =
        views(dialog().window!!.decorView).first { it.isClickable && it.contentDescription?.startsWith(text) == true || (it as? TextView)?.text == text && it.isClickable }

    private fun click(text: String) {
        row(text).performClick()
        idle()
    }

    private fun tag(tag: String): View = content.findViewWithTag(tag)

    /** Only writes when -Dnoblex.screenshots=<dir> is given; used to review the design. */
    private fun screenshot(name: String) {
        val directory = System.getProperty("noblex.screenshots")?.takeIf(String::isNotEmpty) ?: return
        val bitmap = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        activity.window.decorView.draw(canvas)
        ShadowDialog.getLatestDialog()?.takeIf(Dialog::isShowing)?.window?.let { window ->
            canvas.drawColor(Color.argb((window.attributes.dimAmount * 255).toInt(), 0, 0, 0))
            val decor = window.decorView
            val side = window.attributes.height == ViewGroup.LayoutParams.MATCH_PARENT
            canvas.translate(if (side) 1920f - decor.width else (1920f - decor.width) / 2, if (side) 0f else (1080f - decor.height) / 2)
            decor.draw(canvas)
        }
        File(directory).mkdirs()
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun homeShowsAppsAndFocusesTheFirst() {
        launch()
        assertNotNull(tag("app:app.test.n0"))
        assertTrue((activity.window.currentFocus?.tag as String).startsWith("app:"))
        screenshot("01-inicio")
    }

    @Test
    fun switchingCategoriesReusesTheSameCards() {
        launch()
        val before = tag("app:app.test.n0")
        tag("chip:Herramientas").performClick()
        idle()
        assertNotNull(tag("tool:search"))
        screenshot("02-herramientas")
        tag("chip:Todas").performClick()
        idle()
        assertTrue(before === tag("app:app.test.n0"))
        assertEquals(1f, tag("app:app.test.n0").alpha, 0f)
        assertEquals(0f, tag("app:app.test.n0").translationY, 0f)
    }

    @Test
    fun appearanceMenuAppliesLiveAndPersists() {
        launch()
        press(KeyEvent.KEYCODE_MENU)
        dialog().dismiss()
        tag("settings").performClick()
        idle()
        assertEquals("Ajustes", title())
        screenshot("03-ajustes")
        click("Apariencia")
        assertEquals("Apariencia", title())
        val cards = row("Tamaño de tarjetas")
        assertTrue(cards.requestFocus())
        cards.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
        idle()
        assertEquals(CardSize.LARGE, preferences.appearance().cardSize)
        cards.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT))
        cards.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT))
        idle()
        assertEquals(CardSize.COMPACT, preferences.appearance().cardSize)
        assertTrue(dialog().isShowing)
        click("Mostrar nombres")
        assertFalse(preferences.appearance().showLabels)
        screenshot("04-apariencia")
    }

    @Test
    fun everyPresetRendersWithFocus() {
        launch()
        StylePreset.entries.forEach { preset ->
            activity.applyLook(preset.applyTo(activity.look))
            settle()
            assertNotNull(preset.label, activity.window.currentFocus)
            screenshot("05-estilo-${preset.name.lowercase()}")
        }
    }

    @Test
    fun everyMenuOpens() {
        launch()
        listOf(
            "Fondo de pantalla", "Pantalla de inicio", "Rendimiento", "Imagen y vídeo", "Categorías",
            "Respaldo y migración", "Centro de actualizaciones", "Ayuda",
        ).forEachIndexed { index, entry ->
            activity.showSettings()
            idle()
            click(entry)
            settle()
            assertTrue(entry, dialog().isShowing)
            assertEquals(entry, title())
            screenshot("06-menu-$index")
            dialog().dismiss()
        }
    }

    @Test
    fun backReturnsToTheParentMenuWithItsFocus() {
        launch()
        activity.showSettings()
        idle()
        click("Rendimiento")
        dialog().cancel()
        idle()
        assertEquals("Ajustes", title())
        assertTrue(dialog().currentFocus?.contentDescription?.startsWith("Rendimiento") == true)
    }

    @Test
    fun numberKeysOpenFavorites() {
        preferences.toggleFavorite("app.test.n2")
        launch()
        press(KeyEvent.KEYCODE_2)
        assertNull(shadowOf(activity).nextStartedActivity)
        press(KeyEvent.KEYCODE_1)
        assertEquals("app.test.n2", shadowOf(activity).nextStartedActivity.component?.packageName)
        assertEquals(listOf("app.test.n2"), preferences.recentPackages())
    }

    @Test
    fun idleClockAppearsAndFirstKeyOnlyWakes() {
        preferences.setAppearance(Appearance(idle = IdleDelay.THREE))
        launch()
        controller.windowFocusChanged(true)
        val idleScreen = views(content).filterIsInstance<IdleScreen>().single()
        assertEquals(View.GONE, idleScreen.visibility)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(4))
        assertEquals(View.VISIBLE, idleScreen.visibility)
        screenshot("07-reposo")
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(View.GONE, idleScreen.visibility)
        assertNull(shadowOf(activity).nextStartedActivity)
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertNotNull(shadowOf(activity).nextStartedActivity)
    }

    @Test
    fun wronglyTypedPreferencesNeverCrashHome() {
        RuntimeEnvironment.getApplication().getSharedPreferences("launcher", 0).edit()
            .putString("wallpaper_dim", "x").putInt("look.scene", 3).putString("look.labels", "x").commit()
        launch()
        assertEquals(Appearance(), activity.look)
    }

    @Test
    fun survivesStopStartAndMemoryPressure() {
        launch()
        @Suppress("DEPRECATION")
        activity.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(VisualLevel.ESSENTIAL, activity.performance().level)
        controller.pause().stop()
        @Suppress("DEPRECATION")
        activity.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        controller.start().resume()
        settle()
        assertEquals(VisualLevel.BALANCED, minOf(activity.performance().level, VisualLevel.BALANCED))
        controller.pause().stop().destroy()
    }

    private companion object {
        val NAMES = listOf("Biblioteca", "Cine Club", "Deportes", "Documentales", "Juegos", "Música", "Noticias", "Películas", "Radio", "Series", "Teatro", "Viajes")
    }
}
