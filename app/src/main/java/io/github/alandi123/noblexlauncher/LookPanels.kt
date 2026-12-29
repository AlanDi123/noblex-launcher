package io.github.alandi123.noblexlauncher

import android.app.Activity
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.widget.TextView
import java.util.Locale

/** What the personalization menus need from the home screen. */
interface LookHost {
    val activity: Activity
    val look: Appearance
    val hasUserImage: Boolean
    val userImageActive: Boolean
    fun panel(): PanelDialog
    fun applyLook(look: Appearance)
    fun showSettings()
    fun chooseWallpaper()
    fun showWallpaperDim()
    fun useScene(scene: Scene)
    fun useUserImage()
    fun askUserName(onDone: () -> Unit)
    fun performance(): PerformanceSnapshot
    fun displayMode(): String?
    fun tryDisplayMode(option: DisplayModes.Option?)
    fun loadDecoders(onReady: (List<String>) -> Unit)
}

class PerformanceSnapshot(
    val device: DeviceProfile,
    val level: VisualLevel,
    val limitedByHeat: Boolean,
    val limitedByMemory: Boolean,
    val thermalStatus: Int?,
    val frames: Int,
    val slowFrames: Int,
)

/** Personalization, home screen, wallpaper, performance and video menus. Options apply live. */
class LookPanels(private val host: LookHost) {
    private val look get() = host.look

    fun showAppearance() {
        host.panel().side().title("Apariencia")
            .item("Estilos rápidos", "Cambia todo el aspecto con un botón", R.drawable.ic_style) { showPresets() }
            .section("Color y forma")
            .choice("Color de acento", options = AccentChoice.entries, initial = look.accent) { host.applyLook(look.copy(accent = it)) }
            .choice("Esquinas", options = CornerStyle.entries, initial = look.corners) { host.applyLook(look.copy(corners = it)) }
            .section("Aplicaciones")
            .choice("Distribución", options = HomeLayout.entries, initial = look.layout) { host.applyLook(look.copy(layout = it)) }
            .choice("Tamaño de tarjetas", options = CardSize.entries, initial = look.cardSize) { host.applyLook(look.copy(cardSize = it)) }
            .toggle("Mostrar nombres", initial = look.showLabels) { host.applyLook(look.copy(showLabels = it)) }
            .section("Movimiento")
            .choice("Animaciones", options = AnimationSpeed.entries, initial = look.speed) { host.applyLook(look.copy(speed = it)) }
            .choice("Zoom al enfocar", options = FocusZoom.entries, initial = look.zoom) { host.applyLook(look.copy(zoom = it)) }
            .section("Restablecer")
            .item("Volver al aspecto original", "Conserva tu nombre, reloj y atajos", R.drawable.ic_update) {
                applyPreset(StylePreset.CLASSIC)
                showAppearance()
            }
            .back { host.showSettings() }
            .show()
    }

    private fun showPresets() {
        val panel = host.panel().side().title("Estilos rápidos")
        StylePreset.entries.forEach { preset ->
            panel.item(preset.label, preset.description) {
                applyPreset(preset)
                showPresets()
            }
        }
        panel.back { showAppearance() }.show()
    }

    /** A preset never replaces a personal photo; only the generated wallpaper underneath changes. */
    private fun applyPreset(preset: StylePreset) = host.applyLook(preset.applyTo(look))

    fun showHomeScreen() {
        host.panel().side().title("Pantalla de inicio")
            .section("Saludo")
            .toggle("Mostrar saludo", "Cambia según la hora del día", look.greeting) { host.applyLook(look.copy(greeting = it)) }
            .item("Tu nombre", trailing = look.userName.ifEmpty { "Sin definir" }) { host.askUserName { showHomeScreen() } }
            .section("Reloj")
            .toggle("Formato de 24 horas", initial = look.clock24) { host.applyLook(look.copy(clock24 = it)) }
            .toggle("Mostrar fecha", initial = look.showDate) { host.applyLook(look.copy(showDate = it)) }
            .choice(
                "Reloj de reposo", "Reloj grande tras un tiempo sin usar el control. No impide que el TV se apague solo.",
                IdleDelay.entries, look.idle,
            ) { host.applyLook(look.copy(idle = it)) }
            .section("Elementos")
            .toggle("Wi-Fi y Bluetooth", initial = look.showStatus) { host.applyLook(look.copy(showStatus = it)) }
            .toggle("Ayuda del control remoto", initial = look.showHints) { host.applyLook(look.copy(showHints = it)) }
            .toggle("Atajos numéricos", "Las teclas 1 a 9 abren tus favoritos en orden", look.numberKeys) {
                host.applyLook(look.copy(numberKeys = it))
            }
            .back { host.showSettings() }
            .show()
    }

    fun showWallpaper() {
        val panel = host.panel().side().title("Fondo de pantalla").section("Fondos incluidos")
        Scene.entries.forEach { scene ->
            val active = !host.userImageActive && look.scene == scene
            panel.item(scene.label, trailing = if (active) "En uso" else null) {
                host.useScene(scene)
                showWallpaper()
            }
        }
        panel.section("Tu imagen")
        if (host.hasUserImage) {
            panel.item("Mi imagen", trailing = if (host.userImageActive) "En uso" else null) {
                host.useUserImage()
                showWallpaper()
            }
        }
        panel.item("Elegir imagen", "Se recorta a la resolución exacta de la pantalla") { host.chooseWallpaper() }
            .section("Efectos")
            .item("Brillo del fondo", "No cambia el brillo del televisor") { host.showWallpaperDim() }
            .toggle("Atenuación nocturna", "Oscurece el fondo entre las 22:00 y las 7:00", look.nightDim) {
                host.applyLook(look.copy(nightDim = it))
            }
            .toggle("Profundidad", "El fondo acompaña tu recorrido. Requiere nivel Completo.", look.parallax) {
                host.applyLook(look.copy(parallax = it))
            }
            .toggle("Fondo con movimiento", "Acercamiento lento y continuo. Usa más GPU; requiere nivel Completo.", look.livingWallpaper) {
                host.applyLook(look.copy(livingWallpaper = it))
            }
            .back { host.showSettings() }
            .show()
    }

    fun showPerformance() {
        val stats = TextView(host.activity).apply {
            textSize = 15f
            setTextColor(Color.rgb(214, 226, 222))
            setLineSpacing(0f, 1.15f)
            val pad = (8 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }
        val handler = Handler(Looper.getMainLooper())
        var cpu = Process.getElapsedCpuTime()
        var clock = SystemClock.elapsedRealtime()
        val update = object : Runnable {
            override fun run() {
                val cpuNow = Process.getElapsedCpuTime()
                val clockNow = SystemClock.elapsedRealtime()
                val cores = host.performance().device.cores.coerceAtLeast(1)
                val usage = if (clockNow > clock) (cpuNow - cpu) * 100f / (clockNow - clock) / cores else 0f
                cpu = cpuNow
                clock = clockNow
                stats.text = describe(host.performance(), usage.coerceIn(0f, 100f))
                handler.postDelayed(this, STATS_INTERVAL_MS)
            }
        }
        update.run()
        host.panel().side().title("Rendimiento")
            .choice(
                "Modo", "Automático mide el televisor y ajusta los efectos solo",
                PerformanceMode.entries, look.performance,
            ) {
                host.applyLook(look.copy(performance = it))
                stats.text = describe(host.performance(), 0f)
            }
            .view(stats)
            .onDismiss { handler.removeCallbacks(update) }
            .back { host.showSettings() }
            .show()
    }

    private fun describe(now: PerformanceSnapshot, cpuPercent: Float): String {
        val memory = DeviceProfile.memory(host.activity)
        val free = memory?.availMem?.div(DeviceProfile.BYTES_PER_MB)
        val reason = when {
            now.limitedByHeat -> " (limitado por temperatura)"
            now.limitedByMemory -> " (limitado por memoria)"
            else -> ""
        }
        return buildString {
            append("Nivel visual: ${now.level.label}$reason\n")
            append(
                if (now.frames == 0) "Fluidez: sin datos todavía; navega un poco\n"
                else "Fluidez: ${now.frames - now.slowFrames} de ${now.frames} cuadros a tiempo\n",
            )
            append(String.format(Locale.getDefault(), "CPU usada por el launcher: %.1f %%\n", cpuPercent))
            append("Procesador: ${now.device.cores} núcleos")
            now.device.maxFrequencyMhz?.let { append(", hasta $it MHz") }
            append("\nMemoria: ${free ?: "?"} MB libres de ${now.device.totalRamMb} MB")
            if (now.device.lowRam) append(" (equipo de poca memoria)")
            append("\nTemperatura: ${thermalLabel(now.thermalStatus)}")
        }
    }

    private fun thermalLabel(status: Int?) = when (status) {
        null -> "no informada por este televisor"
        0 -> "normal"
        1 -> "algo elevada"
        2 -> "moderada; se reducen efectos"
        else -> "alta; solo efectos esenciales"
    }

    fun showVideo() {
        val activity = host.activity
        val metrics = activity.resources.displayMetrics
        val details = TextView(activity).apply {
            textSize = 15f
            setTextColor(Color.rgb(214, 226, 222))
            setLineSpacing(0f, 1.15f)
            val pad = (8 * metrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }
        val head = "Interfaz: ${metrics.widthPixels}×${metrics.heightPixels}\n" +
            "Modo actual: ${DisplayModes.current(activity)}\n" +
            "HDR: ${DisplayModes.hdr(activity)}\n\nVídeo por hardware\n"
        details.text = head + "Consultando…"
        host.loadDecoders { lines ->
            details.text = head + lines.ifEmpty { listOf("Este televisor no informa sus decodificadores.") }.joinToString("\n")
        }
        val modes = DisplayModes.options(activity)
        val selected = modes.firstOrNull { it.key == host.displayMode() }
        host.panel().side().title("Imagen y vídeo")
            .item(
                "Modo de pantalla", if (modes.size > 1) "Resolución y frecuencia mientras usas NOBLEX" else "Este televisor ofrece un solo modo",
                trailing = selected?.label ?: "Automático",
            ) { if (modes.size > 1) showModes(modes, selected) else showVideo() }
            .item("Ajustes de imagen del televisor", "Abre los ajustes de Android") {
                SystemShortcuts.openDisplay(activity)
            }
            .view(details)
            .back { host.showSettings() }
            .show()
    }

    private fun showModes(modes: List<DisplayModes.Option>, selected: DisplayModes.Option?) {
        val panel = host.panel().side().title("Modo de pantalla")
            .message("Android decide si lo acepta. Cada aplicación elige su propia resolución de vídeo; esto no la cambia.")
            .item("Automático", "Recomendado", trailing = if (selected == null) "En uso" else null) { host.tryDisplayMode(null) }
        modes.forEach { mode ->
            panel.item(mode.label, trailing = if (mode.key == selected?.key) "En uso" else null) { host.tryDisplayMode(mode) }
        }
        panel.back { showVideo() }.show()
    }

    companion object {
        private const val STATS_INTERVAL_MS = 1500L
    }
}
