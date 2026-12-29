package io.github.alandi123.noblexlauncher

/** A persisted option: [id] is what is stored on disk, [label] is what the user reads. */
interface Choice {
    val id: String
    val label: String
}

enum class AccentChoice(override val id: String, override val label: String, val color: Int) : Choice {
    AUTO("auto", "Según el fondo", 0xFFD9E3E1.toInt()),
    MIST("mist", "Niebla", 0xFFD9E3E1.toInt()),
    OCEAN("ocean", "Océano", 0xFF7CC4F5.toInt()),
    EMERALD("emerald", "Esmeralda", 0xFF7FE0B0.toInt()),
    AMBER("amber", "Ámbar", 0xFFFFCB6B.toInt()),
    CORAL("coral", "Coral", 0xFFFF9E80.toInt()),
    RUBY("ruby", "Rubí", 0xFFFF8A9B.toInt()),
    VIOLET("violet", "Violeta", 0xFFB9A5FF.toInt()),
    PINK("pink", "Rosa", 0xFFF5A3D7.toInt()),
}

/** Artwork is always 16:9 inside a 10 dp card padding, so TV banners are never distorted. */
enum class CardSize(override val id: String, override val label: String, val widthDp: Int, val artworkDp: Int) : Choice {
    COMPACT("compact", "Compacto", 172, 86),
    NORMAL("normal", "Normal", 212, 108),
    LARGE("large", "Grande", 260, 135),
}

enum class CornerStyle(override val id: String, override val label: String, val cardDp: Int, val controlDp: Int) : Choice {
    SQUARE("square", "Rectas", 4, 6),
    SOFT("soft", "Suaves", 16, 24),
    ROUND("round", "Muy redondas", 26, 30),
}

enum class HomeLayout(override val id: String, override val label: String) : Choice {
    ROW("row", "Fila"),
    GRID("grid", "Cuadrícula"),
}

enum class FocusZoom(override val id: String, override val label: String, val scale: Float) : Choice {
    NONE("none", "Sin zoom", 1f),
    SUBTLE("subtle", "Sutil", 1.03f),
    NORMAL("normal", "Normal", 1.06f),
    WIDE("wide", "Amplio", 1.1f),
}

enum class AnimationSpeed(override val id: String, override val label: String, val factor: Float) : Choice {
    OFF("off", "Desactivadas", 0f),
    FAST("fast", "Rápidas", 0.65f),
    NORMAL("normal", "Normales", 1f),
    SMOOTH("smooth", "Suaves", 1.5f),
}

enum class PerformanceMode(override val id: String, override val label: String) : Choice {
    AUTO("auto", "Automático"),
    QUALITY("quality", "Máxima calidad"),
    BALANCED("balanced", "Equilibrado"),
    SAVER("saver", "Ahorro"),
}

/** Wallpapers drawn once at the exact screen resolution, so they are sharp and add nothing to the APK. */
enum class Scene(override val id: String, override val label: String) : Choice {
    MOUNTAINS("mountains", "Montañas"),
    AURORA("aurora", "Aurora"),
    OCEAN("ocean", "Océano profundo"),
    SUNSET("sunset", "Atardecer"),
    NEBULA("nebula", "Nebulosa"),
    MIDNIGHT("midnight", "Medianoche"),
}

enum class IdleDelay(override val id: String, override val label: String, val minutes: Int) : Choice {
    OFF("off", "Desactivado", 0),
    THREE("3", "3 minutos", 3),
    FIVE("5", "5 minutos", 5),
    TEN("10", "10 minutos", 10),
}

/** Every look-and-feel option. Immutable, Android-free, and tolerant to unknown or damaged stored values. */
data class Appearance(
    val accent: AccentChoice = AccentChoice.AUTO,
    val cardSize: CardSize = CardSize.NORMAL,
    val corners: CornerStyle = CornerStyle.SOFT,
    val layout: HomeLayout = HomeLayout.ROW,
    val zoom: FocusZoom = FocusZoom.NORMAL,
    val speed: AnimationSpeed = AnimationSpeed.NORMAL,
    val performance: PerformanceMode = PerformanceMode.AUTO,
    val scene: Scene = Scene.MOUNTAINS,
    val idle: IdleDelay = IdleDelay.OFF,
    val showLabels: Boolean = true,
    val showHints: Boolean = true,
    val showStatus: Boolean = true,
    val showDate: Boolean = true,
    val clock24: Boolean = true,
    val greeting: Boolean = true,
    val parallax: Boolean = true,
    val livingWallpaper: Boolean = false,
    val nightDim: Boolean = false,
    val numberKeys: Boolean = true,
    val userName: String = "",
) {
    /** Booleans are stored as 0/1 because the backup format only carries strings, ints and string sets. */
    fun toEntries(): Map<String, Any> = mapOf(
        KEY_ACCENT to accent.id,
        KEY_CARD_SIZE to cardSize.id,
        KEY_CORNERS to corners.id,
        KEY_LAYOUT to layout.id,
        KEY_ZOOM to zoom.id,
        KEY_SPEED to speed.id,
        KEY_PERFORMANCE to performance.id,
        KEY_SCENE to scene.id,
        KEY_IDLE to idle.id,
        KEY_LABELS to showLabels.toInt(),
        KEY_HINTS to showHints.toInt(),
        KEY_STATUS to showStatus.toInt(),
        KEY_DATE to showDate.toInt(),
        KEY_CLOCK24 to clock24.toInt(),
        KEY_GREETING to greeting.toInt(),
        KEY_PARALLAX to parallax.toInt(),
        KEY_LIVING to livingWallpaper.toInt(),
        KEY_NIGHT to nightDim.toInt(),
        KEY_NUMBERS to numberKeys.toInt(),
        KEY_NAME to userName,
    )

    companion object {
        const val MAX_NAME_LENGTH = 20
        private const val KEY_ACCENT = "look.accent"
        private const val KEY_CARD_SIZE = "look.card_size"
        private const val KEY_CORNERS = "look.corners"
        private const val KEY_LAYOUT = "look.layout"
        private const val KEY_ZOOM = "look.zoom"
        private const val KEY_SPEED = "look.speed"
        private const val KEY_PERFORMANCE = "look.performance"
        const val KEY_SCENE = "look.scene"
        private const val KEY_IDLE = "look.idle"
        private const val KEY_LABELS = "look.labels"
        private const val KEY_HINTS = "look.hints"
        private const val KEY_STATUS = "look.status"
        private const val KEY_DATE = "look.date"
        private const val KEY_CLOCK24 = "look.clock24"
        private const val KEY_GREETING = "look.greeting"
        private const val KEY_PARALLAX = "look.parallax"
        private const val KEY_LIVING = "look.living_wallpaper"
        private const val KEY_NIGHT = "look.night_dim"
        private const val KEY_NUMBERS = "look.number_keys"
        private const val KEY_NAME = "look.user_name"

        val KEYS: Set<String> = Appearance().toEntries().keys

        fun fromEntries(entries: Map<String, *>): Appearance {
            val base = Appearance()
            fun flag(key: String, default: Boolean) = (entries[key] as? Int)?.let { it != 0 } ?: default
            return Appearance(
                accent = pick(entries[KEY_ACCENT], base.accent),
                cardSize = pick(entries[KEY_CARD_SIZE], base.cardSize),
                corners = pick(entries[KEY_CORNERS], base.corners),
                layout = pick(entries[KEY_LAYOUT], base.layout),
                zoom = pick(entries[KEY_ZOOM], base.zoom),
                speed = pick(entries[KEY_SPEED], base.speed),
                performance = pick(entries[KEY_PERFORMANCE], base.performance),
                scene = pick(entries[KEY_SCENE], base.scene),
                idle = pick(entries[KEY_IDLE], base.idle),
                showLabels = flag(KEY_LABELS, base.showLabels),
                showHints = flag(KEY_HINTS, base.showHints),
                showStatus = flag(KEY_STATUS, base.showStatus),
                showDate = flag(KEY_DATE, base.showDate),
                clock24 = flag(KEY_CLOCK24, base.clock24),
                greeting = flag(KEY_GREETING, base.greeting),
                parallax = flag(KEY_PARALLAX, base.parallax),
                livingWallpaper = flag(KEY_LIVING, base.livingWallpaper),
                nightDim = flag(KEY_NIGHT, base.nightDim),
                numberKeys = flag(KEY_NUMBERS, base.numberKeys),
                userName = cleanName(entries[KEY_NAME] as? String ?: ""),
            )
        }

        fun cleanName(raw: String): String = raw.trim().replace(Regex("\\s+"), " ").take(MAX_NAME_LENGTH).trim()

        private inline fun <reified T> pick(stored: Any?, default: T): T where T : Enum<T>, T : Choice =
            enumValues<T>().firstOrNull { it.id == stored } ?: default

        private fun Boolean.toInt() = if (this) 1 else 0
    }
}

/** One-press looks. They change style only and keep personal choices (name, clock, idle screen, shortcuts). */
enum class StylePreset(val label: String, val description: String) {
    CLASSIC("Clásico", "Montañas, tarjetas normales y color según el fondo"),
    CINEMA("Cine", "Atardecer, tarjetas grandes y tonos ámbar"),
    NEON("Neón", "Nebulosa violeta y formas muy redondas"),
    MINIMAL("Minimalista", "Medianoche, sin textos ni distracciones"),
    CATALOG("Catálogo", "Cuadrícula compacta para ver más aplicaciones"),
    ;

    fun applyTo(current: Appearance): Appearance {
        val style = when (this) {
            CLASSIC -> Appearance()
            CINEMA -> Appearance(
                accent = AccentChoice.AMBER, cardSize = CardSize.LARGE, zoom = FocusZoom.WIDE,
                speed = AnimationSpeed.SMOOTH, scene = Scene.SUNSET, showHints = false,
            )
            NEON -> Appearance(
                accent = AccentChoice.VIOLET, corners = CornerStyle.ROUND, zoom = FocusZoom.WIDE, scene = Scene.NEBULA,
            )
            MINIMAL -> Appearance(
                accent = AccentChoice.MIST, zoom = FocusZoom.SUBTLE, scene = Scene.MIDNIGHT,
                showLabels = false, showHints = false, showStatus = false,
            )
            CATALOG -> Appearance(
                accent = AccentChoice.OCEAN, cardSize = CardSize.COMPACT, layout = HomeLayout.GRID,
                scene = Scene.OCEAN, showHints = false,
            )
        }
        return current.copy(
            accent = style.accent, cardSize = style.cardSize, corners = style.corners, layout = style.layout,
            zoom = style.zoom, speed = style.speed, scene = style.scene, showLabels = style.showLabels,
            showHints = style.showHints, showStatus = style.showStatus,
        )
    }
}
