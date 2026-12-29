package io.github.alandi123.noblexlauncher

import android.animation.Animator
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.app.Activity
import android.app.ActivityOptions
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.res.ColorStateList
import android.net.ConnectivityManager
import android.net.Network
import android.view.inputmethod.EditorInfo
import android.bluetooth.BluetoothAdapter
import java.io.ByteArrayOutputStream
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.LightingColorFilter
import android.graphics.Rect
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.text.InputFilter
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.Interpolator
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

open class LauncherActivity : Activity(), LookHost {
    private val preferences by lazy { LauncherPreferences(this) }
    private val appDiscovery by lazy { AppDiscovery(this) }
    private val tvInputRepository by lazy { TvInputRepository(this) }
    private val changhongTvAdapter by lazy { ChanghongTvAdapter(this) }
    private val backupManager by lazy { BackupManager(this, preferences) }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { task ->
        // Icons and wallpapers must never compete with the UI thread on a small processor.
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            task.run()
        }, "noblex-worker")
    }
    private val wallpaperStore by lazy { WallpaperStore(this) }
    private val deviceProfile by lazy { DeviceProfile.read(this) }
    private val lookPanels by lazy { LookPanels(this) }
    private val panelFocus = HashMap<String, Int>()

    final override lateinit var look: Appearance
        private set
    private lateinit var theme: LauncherTheme
    private lateinit var governor: PerformanceGovernor
    private lateinit var budget: VisualBudget
    private lateinit var frameMonitor: FrameMonitor
    private var wallpaperAccent: Int? = null
    private var thermalStatus: Int? = null
    private var stopThermalUpdates: (() -> Unit)? = null
    private var framesSeen = 0
    private var framesSlow = 0
    private var livingAnimator: Animator? = null
    private val entranceAnimators = ArrayList<Animator>()
    private val cardCache = HashMap<String, CachedCard>()
    private var swallowKeyUp = NO_KEY

    private class CachedCard(val app: LaunchableApp, val favorite: Boolean, val view: View)

    private var apps = emptyList<LaunchableApp>()
    private var appsLoaded = false
    private var currentFilter = FILTER_ALL
    private var destroyed = false

    private lateinit var wallpaperView: ImageView
    private lateinit var root: FrameLayout
    private lateinit var contentRoot: LinearLayout
    private lateinit var headerHost: FrameLayout
    private lateinit var idleScreen: IdleScreen
    private lateinit var contentHost: LinearLayout
    private lateinit var clockView: TextView
    private lateinit var dateView: TextView
    private lateinit var updateBadge: TextView
    private lateinit var wifiPillStatus: TextView
    private lateinit var bluetoothPillStatus: TextView
    private var wallpaperLoaded = false
    private var firstCardTag: String? = null
    private var started = false
    private var networkCallbackRegistered = false

    private val clockRunnable = object : Runnable {
        override fun run() {
            updateClock()
            applyDim()
            if (idleScreen.visibility == View.VISIBLE) idleScreen.drift(budget.focusMs * 6)
            val now = System.currentTimeMillis()
            mainHandler.postDelayed(this, CLOCK_UPDATE_MS - now % CLOCK_UPDATE_MS + 50L)
        }
    }

    private val idleRunnable = Runnable { enterIdle() }

    private val reloadAppsRunnable = Runnable { reloadApps() }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            mainHandler.removeCallbacks(reloadAppsRunnable)
            mainHandler.postDelayed(reloadAppsRunnable, PACKAGE_CHANGE_DEBOUNCE_MS)
        }
    }

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refreshStatusPills()
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = postStatusRefresh()
        override fun onLost(network: Network) = postStatusRefresh()
        override fun onCapabilitiesChanged(network: Network, capabilities: android.net.NetworkCapabilities) = postStatusRefresh()
    }

    private fun postStatusRefresh() {
        mainHandler.removeCallbacks(statusRunnable)
        mainHandler.postDelayed(statusRunnable, STATUS_DEBOUNCE_MS)
    }

    private val statusRunnable = Runnable { refreshStatusPills() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        look = preferences.appearance()
        theme = LauncherTheme(this, accentColor(), look.corners)
        governor = PerformanceGovernor(look.performance, deviceProfile.startLevel())
        budget = VisualBudget.of(governor.level, look)
        setContentView(buildShell())
        frameMonitor = FrameMonitor(window, DisplayModes.frameIntervalNanos(this)) { total, slow ->
            mainHandler.post { onFramesMeasured(total, slow) }
        }
        DisplayModes.apply(this, preferences.displayMode())
        refreshContent(FOCUS_FIRST_CARD)
        scheduleUpdates()
        if (savedInstanceState == null && !preferences.introSeen()) {
            mainHandler.post { if (!isFinishing && !isDestroyed) showIntro() }
        }
    }

    /** Separate so tests can open HOME without WorkManager. */
    protected open fun scheduleUpdates() = UpdateScheduler.schedule(this)

    override fun onStart() {
        super.onStart()
        started = true
        governor.onMemory(DeviceProfile.memory(this)?.lowMemory ?: false)
        updateBudget()
        startThermalUpdates()
        frameMonitor.start()
        scheduleIdle()
        registerReceiver(
            packageReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addDataScheme("package")
            },
        )
        registerReceiver(statusReceiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
        try {
            (getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)?.registerDefaultNetworkCallback(networkCallback)
            networkCallbackRegistered = true
        } catch (_: RuntimeException) {
            networkCallbackRegistered = false
        }
        refreshStatusPills()
        loadWallpaperIfNeeded()
        reloadApps()
        refreshUpdateBadge()
        mainHandler.removeCallbacks(clockRunnable)
        mainHandler.post(clockRunnable)
    }

    override fun onStop() {
        started = false
        frameMonitor.stop()
        stopThermalUpdates?.invoke()
        stopThermalUpdates = null
        mainHandler.removeCallbacks(idleRunnable)
        leaveIdle(animate = false)
        updateLivingWallpaper()
        mainHandler.removeCallbacks(clockRunnable)
        mainHandler.removeCallbacks(reloadAppsRunnable)
        mainHandler.removeCallbacks(statusRunnable)
        unregisterReceiver(packageReceiver)
        unregisterReceiver(statusReceiver)
        if (networkCallbackRegistered) {
            try {
                (getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)?.unregisterNetworkCallback(networkCallback)
            } catch (_: IllegalArgumentException) {
            }
            networkCallbackRegistered = false
        }
        super.onStop()
    }

    override fun onDestroy() {
        destroyed = true
        worker.shutdownNow()
        mainHandler.removeCallbacksAndMessages(null)
        wallpaperView.setImageDrawable(null)
        super.onDestroy()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_BACKGROUND && !started) {
            wallpaperView.setImageDrawable(null)
            wallpaperLoaded = false
        } else if (level in TRIM_MEMORY_RUNNING_LOW until TRIM_MEMORY_UI_HIDDEN) {
            if (governor.onMemory(true)) updateBudget()
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        // HOME pressed while the launcher is already on top: go back to the start of the dashboard.
        leaveIdle(animate = false)
        val changed = currentFilter != FILTER_ALL
        currentFilter = FILTER_ALL
        refreshContent(FOCUS_FIRST_CARD, animate = changed)
    }

    @Deprecated("Deprecated in Android API; retained for API 28 compatibility.")
    override fun onBackPressed() {
        // A home screen never exits; Back only returns from a filtered view to "Todas".
        if (currentFilter != FILTER_ALL) {
            currentFilter = FILTER_ALL
            refreshContent("$TAG_CHIP$FILTER_ALL", animate = true)
        }
    }

    /** Any key wakes the idle clock, and that first key only wakes: it must not open whatever had focus. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        scheduleIdle()
        if (event.action == KeyEvent.ACTION_DOWN && idleScreen.visibility == View.VISIBLE) {
            swallowKeyUp = event.keyCode
            leaveIdle(animate = true)
            return true
        }
        if (event.keyCode == swallowKeyUp) {
            if (event.action == KeyEvent.ACTION_UP) swallowKeyUp = NO_KEY
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            val tag = window.currentFocus?.tag as? String
            when {
                tag?.startsWith(TAG_APP) == true -> {
                    val packageName = tag.removePrefix(TAG_APP)
                    apps.firstOrNull { it.packageName == packageName }?.let(::showAppActions)
                }
                tag?.startsWith(TAG_CHIP) == true -> {
                    val filter = tag.removePrefix(TAG_CHIP)
                    if (filter in preferences.categories()) showCategoryActions(filter) else showSettings()
                }
                else -> showSettings()
            }
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_SEARCH) {
            askSearch()
            return true
        }
        if (look.numberKeys && keyCode in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 && event?.repeatCount == 0) {
            val position = keyCode - KeyEvent.KEYCODE_1
            val app = visibleApps(FILTER_FAVORITES).getOrNull(position)
            if (app != null) launchApp(app) else toast("No tienes un favorito en la posición ${position + 1}.")
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    @Deprecated("Deprecated in Android API; retained for API 28 compatibility.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_HOME_ROLE) {
            val held = HomeRole.state(this) == HomeRole.State.HELD
            toast(
                if (held) {
                    "Rol asignado. Si INICIO sigue abriendo Google TV, es una regla de Android: " +
                        "su prioridad de sistema (2) gana a cualquier launcher instalado."
                } else {
                    "El rol de inicio no cambió."
                },
                long = true,
            )
            return
        }
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        if (requestCode == REQUEST_IMPORT) {
            confirmImport { backupManager.import(readBackupText(uri)) }
            return
        }
        if (requestCode != REQUEST_WALLPAPER) return
        Toast.makeText(this, "Preparando el fondo…", Toast.LENGTH_SHORT).show()
        runOnWorker {
            val result = try {
                Result.success(wallpaperStore.save(uri, resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels))
            } catch (error: IOException) {
                Result.failure<File>(error)
            } catch (error: SecurityException) {
                Result.failure<File>(IOException("Android no permitió leer la imagen seleccionada.", error))
            } catch (error: OutOfMemoryError) {
                Result.failure<File>(IOException("La imagen es demasiado grande para este dispositivo.", error))
            }
            runOnUiThread {
                result.fold(
                    onSuccess = { file ->
                        preferences.setWallpaperUri(Uri.fromFile(file).toString())
                        reloadWallpaper()
                    },
                    onFailure = { error ->
                        Toast.makeText(this, error.message ?: "No se pudo guardar el fondo.", Toast.LENGTH_LONG).show()
                    },
                )
            }
        }
    }

    private fun readBackupText(uri: Uri): String {
        val output = ByteArrayOutputStream()
        val input = contentResolver.openInputStream(uri) ?: throw IOException("No se pudo leer el archivo.")
        input.use { stream ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
                if (output.size() > PreferencesBackup.MAX_BYTES) throw IOException("El archivo de respaldo es demasiado grande.")
            }
        }
        return output.toString(Charsets.UTF_8.name())
    }

    // ---------------------------------------------------------------- layout

    private fun buildShell(): View {
        root = FrameLayout(this)
        val match = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

        wallpaperView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        root.addView(wallpaperView, match)
        applyDim()
        applyDepth()

        val scrim = View(this).apply {
            background = getDrawable(R.drawable.scrim)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        root.addView(scrim, match)

        contentRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(48), dp(26), dp(48), dp(22))
            clipChildren = false
            clipToPadding = false
        }
        headerHost = FrameLayout(this).apply { addView(buildHeader()) }
        contentRoot.addView(headerHost)
        contentRoot.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        contentHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        contentRoot.addView(contentHost, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
        root.addView(contentRoot, match)
        idleScreen = IdleScreen(this)
        root.addView(idleScreen, match)
        return root
    }

    private fun buildHeader(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        brand.addView(text("NOBLEX", 26f, Color.WHITE, bold = true))
        brand.addView(text("L A U N C H E R", 12f, theme.accent))
        updateBadge = text("", 13f, theme.accent, bold = true).apply { visibility = View.GONE }
        brand.addView(updateBadge)
        row.addView(brand)
        row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

        val wifi = statusPill("Wi-Fi", R.drawable.ic_wifi, TAG_WIFI) { showWifi() }
        wifiPillStatus = wifi.second
        wifi.first.visibility = if (look.showStatus) View.VISIBLE else View.GONE
        row.addView(wifi.first, LinearLayout.LayoutParams(dp(196), dp(52)).apply { marginEnd = dp(12) })
        val bluetooth = statusPill("Bluetooth", R.drawable.ic_bluetooth, TAG_BLUETOOTH) { showBluetooth() }
        bluetoothPillStatus = bluetooth.second
        bluetooth.first.visibility = wifi.first.visibility
        row.addView(bluetooth.first, LinearLayout.LayoutParams(dp(176), dp(52)).apply { marginEnd = dp(12) })

        val settings = statusPill("Ajustes", R.drawable.ic_settings, TAG_SETTINGS) { showSettings() }
        settings.second.visibility = View.GONE
        settings.first.contentDescription = "Ajustes"
        row.addView(settings.first, LinearLayout.LayoutParams(dp(132), dp(52)).apply { marginEnd = dp(26) })

        val clockBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
        }
        clockView = text("", 44f, Color.WHITE, bold = true).apply { gravity = Gravity.END }
        dateView = text("", 17f, Color.rgb(226, 234, 232)).apply {
            gravity = Gravity.END
            visibility = if (look.showDate) View.VISIBLE else View.GONE
        }
        clockBlock.addView(clockView)
        clockBlock.addView(dateView)
        row.addView(clockBlock)
        return row
    }

    /** Focusable header control: icon, name and (optionally) a live status line. */
    private fun statusPill(title: String, icon: Int, tag: String, onClick: () -> Unit): Pair<View, TextView> {
        val glyph = ImageView(this).apply {
            setImageResource(icon)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            imageTintList = ColorStateList.valueOf(Color.rgb(228, 238, 234))
        }
        val name = text(title, 15f, Color.WHITE, bold = true)
        val status = text("", 12f, Color.rgb(200, 214, 211)).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(name)
            addView(status)
        }
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            isClickable = true
            this.tag = tag
            background = theme.chip()
            setPadding(dp(14), 0, dp(12), 0)
            setOnClickListener { onClick() }
            setOnFocusChangeListener { _, focused ->
                val ink = if (focused) theme.ink else Color.WHITE
                name.setTextColor(ink)
                status.setTextColor(if (focused) theme.softInk else Color.rgb(200, 214, 211))
                glyph.imageTintList = ColorStateList.valueOf(if (focused) ink else Color.rgb(228, 238, 234))
            }
        }
        pill.addView(glyph, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(10) })
        pill.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return pill to status
    }

    private fun refreshStatusPills() {
        if (!::wifiPillStatus.isInitialized) return
        val network = ConnectivityStatus.network(this)
        val wifi = ConnectivityStatus.wifiText(network)
        wifiPillStatus.text = wifi
        (wifiPillStatus.parent.parent as View).contentDescription = "Wi-Fi: $wifi"
        val bluetooth = ConnectivityStatus.bluetoothText(ConnectivityStatus.bluetooth())
        bluetoothPillStatus.text = bluetooth
        (bluetoothPillStatus.parent.parent as View).contentDescription = "Bluetooth: $bluetooth"
    }

    /** Rebuilds only the lower area; the wallpaper, clock and header persist across rebuilds. */
    private fun refreshContent(focusTag: String?, animate: Boolean = false) {
        entranceAnimators.forEach(Animator::end)
        entranceAnimators.clear()
        contentHost.removeAllViews()
        firstCardTag = null
        contentHost.addView(sectionTitle(when (currentFilter) {
            FILTER_INPUTS -> "Entradas de TV"
            FILTER_TOOLS -> "Herramientas"
            FILTER_ALL -> if (look.greeting) greeting() else "Tus aplicaciones"
            else -> currentFilter
        }))
        contentHost.addView(buildFilters(), marginBottom = dp(6))
        val area = when {
            currentFilter == FILTER_INPUTS -> buildInputRow()
            !appsLoaded -> message("Cargando aplicaciones…")
            else -> buildAppArea()
        }
        contentHost.addView(area)
        if (look.showHints) {
            val shortcuts = if (look.numberKeys) "  ·  1-9: favoritos" else ""
            contentHost.addView(
                text("MENU: organizar  ·  ATRÁS: volver a Todas$shortcuts", 15f, Color.rgb(205, 218, 215)),
                marginTop = dp(10),
            )
        }
        updateClock()
        refreshStatusPills()
        restoreFocus(focusTag)
        if (animate) playEntrance(area)
    }

    private fun greeting(): String {
        val hello = LauncherLogic.greeting(Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
        return if (look.userName.isEmpty()) hello else "$hello, ${look.userName}"
    }

    private fun restoreFocus(focusTag: String?) {
        val target = focusTag?.takeIf { it != FOCUS_FIRST_CARD }?.let { root.findViewWithTag<View>(it) }
            ?: firstCardTag?.let { contentHost.findViewWithTag<View>(it) }
            ?: contentHost.findViewWithTag("$TAG_CHIP$currentFilter")
        target?.requestFocus()
    }

    private fun buildFilters(): View {
        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            clipChildren = false
            setPadding(0, dp(4), 0, dp(4))
        }
        val filters = listOf(FILTER_FAVORITES, FILTER_ALL, FILTER_RECENT) + preferences.categories() + FILTER_INPUTS
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        filters.forEach { filter ->
            val chip = button(filter) {
                currentFilter = filter
                refreshContent("$TAG_CHIP$filter", animate = true)
            }
            chip.tag = "$TAG_CHIP$filter"
            chip.setPadding(dp(22), 0, dp(22), 0)
            chip.isSelected = currentFilter == filter
            chip.contentDescription = if (currentFilter == filter) "$filter, seleccionado" else filter
            row.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)).apply {
                marginEnd = dp(10)
            })
        }
        scroll.addView(row)
        return scroll
    }

    private fun visibleApps(filter: String = currentFilter): List<LaunchableApp> {
        val hidden = preferences.hiddenApps()
        val favorites = preferences.favorites()
        val order = preferences.orderedPackages()
        val recents = preferences.recentPackages()
        val candidates = apps.filterNot { it.packageName in hidden }
        val validCategories = preferences.categories()
        return when (filter) {
            FILTER_RECENT -> candidates.filter { it.packageName in recents }.sortedBy { recents.indexOf(it.packageName) }
            else -> candidates
                .filter { app ->
                    when (filter) {
                        FILTER_FAVORITES -> app.packageName in favorites
                        FILTER_ALL -> true
                        else -> categoryOf(app, validCategories) == filter
                    }
                }
                .sortedWith(
                    compareByDescending<LaunchableApp> { it.packageName in favorites }
                        .thenBy { order.indexOf(it.packageName).let { index -> if (index < 0) Int.MAX_VALUE else index } }
                        .thenBy { it.label.lowercase() },
                )
        }
    }

    private fun buildAppArea(): View {
        val visibleApps = visibleApps()
        if (visibleApps.isEmpty() && currentFilter != FILTER_TOOLS) {
            return message(
                when (currentFilter) {
                    FILTER_FAVORITES -> "Agrega aplicaciones a Favoritos con MENU."
                    FILTER_RECENT -> "Las aplicaciones que abras aparecerán aquí."
                    else -> "No hay aplicaciones en esta categoría todavía."
                },
            )
        }
        val favorites = preferences.favorites()
        val cards = ArrayList<View>()
        if (currentFilter == FILTER_TOOLS) tools().mapTo(cards, ::createToolCard)
        visibleApps.mapTo(cards) { appCard(it, it.packageName in favorites) }
        return arrange(cards)
    }

    /** Places the cards in the chosen layout and links their position with the wallpaper depth effect. */
    private fun arrange(cards: List<View>): View {
        firstCardTag = cards.firstOrNull()?.tag as? String
        val columns = if (look.layout == HomeLayout.GRID) gridColumns() else cards.size.coerceAtLeast(1)
        // The grid stretches its cards a little so that the columns fill the whole width.
        val cardWidth = if (look.layout == HomeLayout.GRID) gridWidth() / columns - dp(CARD_GAP_DP) else dp(look.cardSize.widthDp)
        cards.forEachIndexed { index, card ->
            card.setTag(R.id.card_position, if (columns > 1) (index % columns) / (columns - 1f) else 0.5f)
        }
        val rows = cards.chunked(columns).map { group ->
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                group.forEach { card ->
                    addView(card, LinearLayout.LayoutParams(cardWidth, dp(cardHeightDp())).apply {
                        marginEnd = dp(CARD_GAP_DP)
                    })
                }
            }
        }
        if (look.layout == HomeLayout.ROW) return CardStrip(this).apply { rows.firstOrNull()?.let(::addView) }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
        }
        rows.forEachIndexed { index, row -> column.addView(row, marginTop = if (index == 0) 0 else dp(CARD_GAP_DP)) }
        return CardGrid(this, dp(GRID_HEIGHT_DP)).apply { addView(column) }
    }

    /** Room for the grid, counting the gap that follows the last card of each row. */
    private fun gridWidth(): Int =
        resources.displayMetrics.widthPixels - dp(2 * 48 + 2 * STRIP_PADDING_DP) + dp(CARD_GAP_DP)

    private fun gridColumns(): Int = (gridWidth() / dp(look.cardSize.widthDp + CARD_GAP_DP)).coerceAtLeast(1)

    private fun cardHeightDp(): Int = look.cardSize.artworkDp + if (look.showLabels) LABELED_EXTRA_DP else PLAIN_EXTRA_DP

    /** Horizontal shelf. Its fading-edge length keeps the next card in view, so there is always a hint of more. */
    private class CardStrip(context: Context) : HorizontalScrollView(context) {
        init {
            val density = resources.displayMetrics.density
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            clipChildren = false
            setFadingEdgeLength((110 * density).toInt())
            setPadding((STRIP_PADDING_DP * density).toInt(), (10 * density).toInt(), (STRIP_PADDING_DP * density).toInt(), (10 * density).toInt())
        }

        // Cards do not overlap, so fading them needs no off-screen buffer.
        override fun hasOverlappingRendering() = false
    }

    private class CardGrid(context: Context, private val maxHeight: Int) : ScrollView(context) {
        private val bleed = (STRIP_PADDING_DP * 4 * resources.displayMetrics.density).toInt()

        init {
            val density = resources.displayMetrics.density
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            clipChildren = false
            setFadingEdgeLength((40 * density).toInt())
            setPadding((STRIP_PADDING_DP * density).toInt(), (10 * density).toInt(), (STRIP_PADDING_DP * density).toInt(), (10 * density).toInt())
        }

        override fun hasOverlappingRendering() = false

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST))

        override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
            super.onSizeChanged(width, height, oldWidth, oldHeight)
            // Focused cards may grow sideways and rows run on to the screen edge, but never over the categories.
            clipBounds = Rect(-bleed, 0, width + bleed, height + bleed * 2)
        }
    }

    /** Reuses card views between categories: switching is then a re-attach instead of a full rebuild. */
    private fun appCard(app: LaunchableApp, favorite: Boolean): View {
        cardCache[app.packageName]?.takeIf { it.app === app && it.favorite == favorite }?.let { cached ->
            (cached.view.parent as? ViewGroup)?.removeView(cached.view)
            cached.view.animate().cancel()
            cached.view.scaleX = 1f
            cached.view.scaleY = 1f
            cached.view.elevation = 0f
            return cached.view
        }
        return createAppCard(app, favorite).also { cardCache[app.packageName] = CachedCard(app, favorite, it) }
    }

    private fun createAppCard(app: LaunchableApp, favorite: Boolean): View {
        val label = text(app.label + if (favorite) "  ★" else "", 16f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setShadowLayer(4f, 0f, 1f, Color.BLACK)
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isFocusable = true
            isClickable = true
            background = theme.card()
            setPadding(dp(10), dp(10), dp(10), dp(8))
            contentDescription = app.label + if (favorite) ", favorita" else ""
            tag = "$TAG_APP${app.packageName}"
            setOnFocusChangeListener { view, hasFocus -> focusScale(view, hasFocus) }
            setOnClickListener { launchApp(app, it) }
            setOnLongClickListener {
                showAppActions(app)
                true
            }
        }
        val artwork = ImageView(this).apply {
            background = theme.tile()
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            if (app.banner != null) {
                setImageDrawable(app.banner)
                scaleType = ImageView.ScaleType.CENTER_CROP
            } else {
                setImageDrawable(app.icon)
                scaleType = ImageView.ScaleType.FIT_CENTER
                setPadding(dp(22), dp(14), dp(22), dp(14))
            }
        }
        card.addView(artwork, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(look.cardSize.artworkDp)))
        if (look.showLabels) card.addView(label, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return card
    }

    private fun focusScale(view: View, hasFocus: Boolean) {
        val scale = if (hasFocus) budget.focusScale else 1f
        view.animate().cancel()
        if (budget.animated) {
            view.animate().scaleX(scale).scaleY(scale).setDuration(budget.focusMs)
                .setInterpolator(if (hasFocus && budget.overshoot) FOCUS_IN else FOCUS_OUT)
        } else {
            view.scaleX = scale
            view.scaleY = scale
        }
        view.elevation = if (hasFocus && budget.shadows) dp(if (budget.glow) 16 else 8).toFloat() else 0f
        if (hasFocus) {
            val shadow = if (budget.glow) theme.accent else Color.BLACK
            view.outlineSpotShadowColor = shadow
            view.outlineAmbientShadowColor = shadow
            (view.getTag(R.id.card_position) as? Float)?.let(::moveDepth)
        }
    }

    private fun playEntrance(area: View) {
        if (budget.entrance == Entrance.NONE) return
        val rise = dp(22).toFloat()
        val cards = ((area as? ViewGroup)?.getChildAt(0) as? ViewGroup)
            ?.let { if (look.layout == HomeLayout.GRID && area is CardGrid) it.getChildAt(0) as? ViewGroup else it }
        val targets = if (budget.entrance == Entrance.STAGGER && cards != null) {
            (0 until minOf(cards.childCount, MAX_STAGGERED)).map(cards::getChildAt)
        } else {
            listOf(area)
        }
        targets.forEachIndexed { index, target ->
            entranceAnimators += ObjectAnimator.ofPropertyValuesHolder(
                target,
                PropertyValuesHolder.ofFloat(View.ALPHA, 0f, 1f),
                PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, rise, 0f),
            ).apply {
                duration = budget.entranceMs
                startDelay = index * budget.entranceMs / 7
                interpolator = FOCUS_OUT
                target.alpha = 0f
                start()
            }
        }
    }

    // ---------------------------------------------------------------- look and performance

    override val activity: Activity get() = this
    override val hasUserImage: Boolean get() = wallpaperStore.userFile.isFile
    override val userImageActive: Boolean get() = preferences.wallpaperUri() != null && hasUserImage

    private fun accentColor(): Int =
        if (look.accent == AccentChoice.AUTO) wallpaperAccent ?: look.accent.color else look.accent.color

    /** Saves and applies every visual option at once, keeping the focused element. */
    override fun applyLook(look: Appearance) {
        val previous = this.look
        this.look = look
        preferences.setAppearance(look)
        if (previous.performance != look.performance) {
            governor = PerformanceGovernor(look.performance, deviceProfile.startLevel())
            thermalStatus?.let(governor::onThermal)
            governor.onMemory(DeviceProfile.memory(this)?.lowMemory ?: false)
        }
        updateBudget()
        rebuildLook()
        if (previous.scene != look.scene && !userImageActive) reloadWallpaper()
        applyDim()
        scheduleIdle()
    }

    private fun rebuildLook() {
        val focusTag = window.currentFocus?.tag as? String ?: FOCUS_FIRST_CARD
        theme = LauncherTheme(this, accentColor(), look.corners)
        cardCache.clear()
        headerHost.removeAllViews()
        headerHost.addView(buildHeader())
        refreshUpdateBadge()
        refreshContent(focusTag)
    }

    private fun updateBudget() {
        budget = VisualBudget.of(governor.level, look)
        applyDepth()
        updateLivingWallpaper()
    }

    private fun onFramesMeasured(total: Int, slow: Int) {
        if (destroyed) return
        framesSeen = total
        framesSlow = slow
        if (governor.onFrames(total, slow)) updateBudget()
    }

    private fun startThermalUpdates() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || stopThermalUpdates != null) return
        val power = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        val listener = PowerManager.OnThermalStatusChangedListener { status ->
            thermalStatus = status
            if (governor.onThermal(status)) updateBudget()
        }
        try {
            power.addThermalStatusListener(mainExecutor, listener)
            stopThermalUpdates = { power.removeThermalStatusListener(listener) }
        } catch (_: RuntimeException) {
            // Some TV firmwares ship without a thermal service; frames and memory still apply.
        }
    }

    override fun performance() = PerformanceSnapshot(
        deviceProfile, governor.level, governor.limitedByHeat, governor.limitedByMemory, thermalStatus, framesSeen, framesSlow,
    )

    override fun loadDecoders(onReady: (List<String>) -> Unit) = runOnWorker {
        val lines = DisplayModes.decoders()
        runOnUiThread { if (!destroyed) onReady(lines) }
    }

    override fun displayMode(): String? = preferences.displayMode()

    /** Reverts by itself: if the panel stays black, waiting is enough to get the picture back. */
    override fun tryDisplayMode(option: DisplayModes.Option?) {
        DisplayModes.apply(this, option?.key)
        if (option == null) {
            preferences.setDisplayMode(null)
            lookPanels.showVideo()
            return
        }
        var keep = false
        var answered = false
        lateinit var dialog: android.app.Dialog
        val expire = Runnable { dialog.dismiss() }
        dialog = panel().title("¿Se ve bien?")
            .message("${option.label}. Si no respondes en ${MODE_CONFIRM_MS / 1000} segundos se recupera el modo anterior.")
            .positive("Conservar") { keep = true; answered = true }
            .negative("Revertir") { answered = true }
            .onDismiss {
                mainHandler.removeCallbacks(expire)
                // Button actions run right after the panel closes, so the result is read on the next turn.
                mainHandler.post {
                    if (keep) preferences.setDisplayMode(option.key) else DisplayModes.apply(this, preferences.displayMode())
                    if (answered) lookPanels.showVideo()
                }
            }
            .show()
        mainHandler.postDelayed(expire, MODE_CONFIRM_MS)
    }

    private fun applyDim(base: Int = preferences.wallpaperDim()) {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val light = 255 - LauncherLogic.effectiveDim(base, look.nightDim, hour) * 255 / 100
        // Darkening while the image is drawn avoids one more full-screen translucent layer per frame.
        wallpaperView.colorFilter = if (light >= 255) null else LightingColorFilter(Color.rgb(light, light, light), 0)
    }

    private fun applyDepth() {
        val scale = if (budget.parallax || budget.livingWallpaper) DEPTH_SCALE else 1f
        if (livingAnimator == null) {
            wallpaperView.scaleX = scale
            wallpaperView.scaleY = scale
        }
        if (!budget.parallax) {
            wallpaperView.animate().cancel()
            wallpaperView.translationX = 0f
            if (wallpaperLoaded) wallpaperView.alpha = 1f
        }
    }

    private fun moveDepth(position: Float) {
        if (!budget.parallax) return
        val reach = resources.displayMetrics.widthPixels * (DEPTH_SCALE - 1f) / 2f * 0.9f
        wallpaperView.animate().translationX((0.5f - position) * 2f * reach)
            .setDuration(budget.focusMs * 3).setInterpolator(FOCUS_OUT)
    }

    /** Runs only while HOME is visible and the governor allows the full level. */
    private fun updateLivingWallpaper() {
        val wanted = started && budget.livingWallpaper
        if (wanted == (livingAnimator != null)) return
        if (!wanted) {
            livingAnimator?.cancel()
            livingAnimator = null
            applyDepth()
            return
        }
        livingAnimator = AnimatorSet().apply {
            playTogether(listOf(View.SCALE_X, View.SCALE_Y).map { property ->
                ObjectAnimator.ofFloat(wallpaperView, property, DEPTH_SCALE, LIVING_SCALE).apply {
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                }
            })
            duration = LIVING_PERIOD_MS
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
    }

    // ---- idle clock

    private fun scheduleIdle() {
        mainHandler.removeCallbacks(idleRunnable)
        if (started && look.idle != IdleDelay.OFF) mainHandler.postDelayed(idleRunnable, look.idle.minutes * 60_000L)
    }

    private fun enterIdle() {
        // A menu, the keyboard or a system screen is on top: try again later instead of hiding behind it.
        if (!hasWindowFocus()) {
            scheduleIdle()
            return
        }
        updateClock()
        idleScreen.animate().cancel()
        idleScreen.alpha = 0f
        idleScreen.visibility = View.VISIBLE
        idleScreen.drift(0L)
        idleScreen.animate().alpha(1f).setDuration(budget.focusMs * 4).withEndAction(null)
        contentRoot.animate().alpha(0f).setDuration(budget.focusMs * 4)
    }

    private fun leaveIdle(animate: Boolean) {
        if (idleScreen.visibility != View.VISIBLE) return
        val duration = if (animate) budget.focusMs * 2 else 0L
        idleScreen.animate().cancel()
        contentRoot.animate().cancel()
        idleScreen.visibility = View.GONE
        if (duration > 0L) {
            contentRoot.animate().alpha(1f).setDuration(duration)
        } else {
            contentRoot.alpha = 1f
        }
    }

    // ---- search

    private fun askSearch() {
        askText("Buscar aplicaciones", "Escribe parte del nombre.", "Nombre de la aplicación", "", accept = "Buscar") { query ->
            val found = LauncherLogic.search(query, apps, LaunchableApp::label)
            val hidden = preferences.hiddenApps()
            val results = panel().title("Resultados para «${query.trim()}»")
            if (found.isEmpty()) results.message("No hay ninguna aplicación instalada con ese nombre.")
            found.take(MAX_RESULTS).forEach { app ->
                results.item(app.label, if (app.packageName in hidden) "Oculta" else categoryOf(app)) { launchApp(app) }
            }
            results.neutral("Buscar otra vez") { askSearch() }.show()
        }
    }

    override fun askUserName(onDone: () -> Unit) {
        askText(
            "Tu nombre", "Aparece en el saludo. Déjalo vacío para quitarlo.", "Nombre", look.userName,
            maxLength = Appearance.MAX_NAME_LENGTH, onCancel = onDone,
        ) { name ->
            applyLook(look.copy(userName = Appearance.cleanName(name)))
            onDone()
        }
    }

    private fun iconCard(tag: String, title: String, subtitle: String, icon: Int, description: String, onClick: () -> Unit): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isFocusable = true
            isClickable = true
            background = theme.card()
            setPadding(dp(10), dp(10), dp(10), dp(8))
            contentDescription = description
            this.tag = tag
            setOnFocusChangeListener { view, hasFocus -> focusScale(view, hasFocus) }
            setOnClickListener { onClick() }
        }
        val artwork = ImageView(this).apply {
            background = theme.tile()
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            setImageResource(icon)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(40), dp(24), dp(40), dp(24))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        card.addView(artwork, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(look.cardSize.artworkDp)))
        card.addView(text(title, 16f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        card.addView(text(subtitle, 12f, Color.rgb(205, 218, 215)).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return card
    }

    private fun createToolCard(tool: Tool): View =
        iconCard("$TAG_TOOL${tool.id}", tool.title, tool.subtitle, tool.icon, "${tool.title}. ${tool.subtitle}") { tool.action() }

    private fun buildInputRow(): View {
        val inputs = tvInputRepository.discover()
        val cards = ArrayList<View>()
        cards += iconCard("${TAG_INPUT}live-tv", "TV en vivo", "Aplicación de TV", R.drawable.ic_tv, "TV en vivo") { openTelevisionApp() }
        inputs.mapTo(cards) { input ->
            val state = TvInputRepository.stateLabel(input.state)
            iconCard(
                "$TAG_INPUT${input.id}", input.label, state,
                if (input.passthrough) R.drawable.ic_input else R.drawable.ic_tv,
                "${input.label}, $state",
            ) { showInputDetails(input) }
        }
        return arrange(cards)
    }

    // ---------------------------------------------------------------- data

    private fun reloadApps() {
        runOnWorker {
            val discovered = appDiscovery.discover()
            runOnUiThread {
                if (destroyed) return@runOnUiThread
                val first = !appsLoaded
                val changed = first || discovered != apps
                apps = discovered
                appsLoaded = true
                if (changed) {
                    cardCache.keys.retainAll(discovered.mapTo(HashSet(), LaunchableApp::packageName))
                    refreshContent(if (first) FOCUS_FIRST_CARD else window.currentFocus?.tag as? String ?: FOCUS_FIRST_CARD, animate = first)
                }
            }
        }
    }

    private fun runOnWorker(block: () -> Unit) {
        try {
            worker.execute(block)
        } catch (_: RejectedExecutionException) {
            // The activity is being destroyed.
        }
    }

    private fun refreshUpdateBadge() {
        val release = preferences.savedReleaseManifest()
        val available = release != null && release.optLong("versionCode", 0L) > BuildConfig.VERSION_CODE
        updateBadge.visibility = if (available) View.VISIBLE else View.GONE
        updateBadge.text = "Actualización ${release?.optString("version").orEmpty()} disponible"
    }

    // ---------------------------------------------------------------- wallpaper

    private fun reloadWallpaper() {
        wallpaperLoaded = false
        loadWallpaperIfNeeded()
    }

    private fun loadWallpaperIfNeeded() {
        if (wallpaperLoaded) return
        val customPath = preferences.wallpaperUri()?.let { Uri.parse(it).path }
        val scene = look.scene
        val metrics = resources.displayMetrics
        val gpuBitmap = window.decorView.isHardwareAccelerated
        runOnWorker {
            val loaded = wallpaperStore.load(customPath, scene, metrics.widthPixels, metrics.heightPixels, gpuBitmap)
            runOnUiThread {
                // A quicker second choice may already be loading; only the current one is shown.
                if (destroyed || loaded == null || scene != look.scene) return@runOnUiThread
                wallpaperLoaded = true
                wallpaperView.setImageBitmap(loaded.bitmap)
                if (budget.animated) {
                    wallpaperView.alpha = 0f
                    wallpaperView.animate().alpha(1f).setDuration(budget.focusMs * 3)
                } else {
                    wallpaperView.alpha = 1f
                }
                if (wallpaperAccent != loaded.accent) {
                    wallpaperAccent = loaded.accent
                    if (look.accent == AccentChoice.AUTO) rebuildLook()
                }
            }
        }
    }

    override fun useScene(scene: Scene) {
        val hadImage = userImageActive
        preferences.setWallpaperUri(null)
        val changed = scene != look.scene
        applyLook(look.copy(scene = scene))
        if (hadImage && !changed) reloadWallpaper()
    }

    override fun useUserImage() {
        preferences.setWallpaperUri(Uri.fromFile(wallpaperStore.userFile).toString())
        reloadWallpaper()
    }

    // ---------------------------------------------------------------- panels

    override fun panel() = PanelDialog(this, theme, budget.focusMs, panelFocus)

    private fun toast(message: String, long: Boolean = false) =
        Toast.makeText(this, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()

    private fun categoryOf(app: LaunchableApp, valid: Collection<String> = preferences.categories()): String =
        preferences.category(app.packageName, LauncherLogic.defaultCategory(app.packageName, app.system), valid)

    private fun showAppActions(app: LaunchableApp) {
        val tag = "$TAG_APP${app.packageName}"
        val favorite = preferences.isFavorite(app.packageName)
        val hidden = app.packageName in preferences.hiddenApps()
        panel()
            .title(app.label)
            .message("Categoría: ${categoryOf(app)}")
            .item(if (favorite) "Quitar de Favoritos" else "Agregar a Favoritos") {
                preferences.toggleFavorite(app.packageName)
                refreshContent(tag)
            }
            .item("Asignar categoría") { chooseCategory(app) }
            .item("Mover antes") { moveApp(app, -1); refreshContent(tag) }
            .item("Mover después") { moveApp(app, 1); refreshContent(tag) }
            .item(if (hidden) "Mostrar aplicación" else "Ocultar aplicación", if (hidden) null else "Se puede restaurar en Ajustes → Aplicaciones ocultas") {
                preferences.toggleHidden(app.packageName)
                refreshContent(null)
            }
            .item("Información y desinstalación", "Espacio, permisos y desinstalar en los ajustes de Android") {
                if (!SystemShortcuts.openAppDetails(this, app.packageName)) toast("Android no permitió abrir los detalles.", long = true)
            }
            .show()
    }

    private fun moveApp(app: LaunchableApp, direction: Int) {
        val visible = visibleApps()
        val index = visible.indexOfFirst { it.packageName == app.packageName }
        val neighbor = visible.getOrNull(index + direction)
        if (index < 0 || neighbor == null) {
            toast("No se puede mover más en esa dirección.")
            return
        }
        val favorites = preferences.favorites()
        if (currentFilter == FILTER_RECENT) {
            toast("Recientes se ordena por uso; usa Todas para reordenar.")
            return
        }
        if ((app.packageName in favorites) != (neighbor.packageName in favorites)) {
            toast("Los favoritos siempre aparecen primero.")
            return
        }
        preferences.move(app.packageName, neighbor.packageName, apps.map(LaunchableApp::packageName))
    }

    private fun chooseCategory(app: LaunchableApp) {
        val categories = preferences.categories()
        val current = categoryOf(app, categories)
        val builder = panel().title("Categoría para ${app.label}")
        categories.forEach { name ->
            builder.item(name, if (name == current) "Categoría actual" else null) {
                preferences.setCategory(app.packageName, name)
                refreshContent("$TAG_APP${app.packageName}")
            }
        }
        builder.item("Crear categoría nueva…") {
            askCategoryName("Nueva categoría", "") { name ->
                if (preferences.addCategory(name)) {
                    val stored = preferences.categories().last { it.equals(name.trim(), ignoreCase = true) }
                    preferences.setCategory(app.packageName, stored)
                    refreshContent("$TAG_APP${app.packageName}")
                } else {
                    toast("Nombre no válido o repetido.", long = true)
                }
            }
        }
        builder.show()
    }

    /** Full category management screen: order, create, rename and delete. */
    private fun manageCategories(focusName: String? = null) {
        val categories = preferences.categories()
        val valid = categories.toSet()
        val counts = apps.groupingBy { categoryOf(it, valid) }.eachCount()
        val builder = panel().title("Categorías").width(700)
        builder.item("Crear categoría nueva", "Agrupa tus aplicaciones a tu manera") {
            askCategoryName("Nueva categoría", "") { name ->
                if (preferences.addCategory(name)) {
                    refreshContent(null)
                    manageCategories(name.trim())
                } else {
                    toast("Nombre no válido o repetido.", long = true)
                    manageCategories()
                }
            }
        }
        categories.forEach { name ->
            val kind = if (preferences.isBuiltInCategory(name)) "integrada" else "personalizada"
            builder.item(name, "${counts[name] ?: 0} aplicaciones · $kind") { showCategoryActions(name) }
        }
        builder.negative("Cerrar") { refreshContent(null) }.show()
    }

    private fun showCategoryActions(category: String) {
        val builtIn = preferences.isBuiltInCategory(category)
        val builder = panel().title(category)
            .message(if (builtIn) "Categoría integrada: puedes cambiar su posición pero no su nombre." else "Categoría personalizada.")
            .item("Mover antes") {
                if (!preferences.moveCategory(category, -1)) toast("Ya está al principio.")
                refreshContent(null)
                manageCategories()
            }
            .item("Mover después") {
                if (!preferences.moveCategory(category, 1)) toast("Ya está al final.")
                refreshContent(null)
                manageCategories()
            }
        if (!builtIn) {
            builder.item("Renombrar categoría") {
                askCategoryName("Renombrar categoría", category) { name ->
                    if (preferences.renameCategory(category, name)) {
                        val renamed = LauncherLogic.normalizeCategory(name, emptyList()) ?: category
                        if (currentFilter == category) currentFilter = renamed
                        refreshContent(null)
                    } else {
                        toast("Nombre no válido o repetido.", long = true)
                    }
                    manageCategories()
                }
            }
            builder.item("Eliminar categoría", "Sus aplicaciones vuelven a su categoría automática") { confirmDeleteCategory(category) }
        }
        builder.negative("Volver") { manageCategories() }.show()
    }

    private fun confirmDeleteCategory(category: String) {
        panel()
            .title("¿Eliminar «$category»?")
            .message("Sus aplicaciones volverán a su categoría automática. No se desinstala nada.")
            .positive("Eliminar") {
                preferences.deleteCategory(category)
                if (currentFilter == category) currentFilter = FILTER_ALL
                refreshContent(null)
                manageCategories()
            }
            .negative("Cancelar") { manageCategories() }
            .show()
    }

    private fun askCategoryName(title: String, initial: String, onName: (String) -> Unit) = askText(
        title, "Máximo ${LauncherLogic.MAX_CATEGORY_LENGTH} caracteres.", "Nombre de categoría", initial,
        onCancel = { if (title.startsWith("Renombrar")) manageCategories() }, onText = onName,
    )

    private fun askText(
        title: String,
        message: String,
        hint: String,
        initial: String,
        accept: String = "Guardar",
        maxLength: Int = 60,
        onCancel: () -> Unit = {},
        onText: (String) -> Unit,
    ) {
        val input = EditText(this).apply {
            this.hint = hint
            filters = arrayOf(InputFilter.LengthFilter(maxLength))
            setText(initial)
            setSelection(text.length)
            isSingleLine = true
            textSize = 20f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(160, 175, 172))
            background = theme.field()
            setPadding(dp(18), dp(12), dp(18), dp(12))
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        val dialog = panel()
            .title(title)
            .message(message)
            .view(input)
            .positive(accept) { onText(input.text.toString()) }
            .negative("Cancelar", onCancel)
            .show()
        // The on-screen keyboard owns DPAD focus while typing, so its Done key must save.
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                dialog.dismiss()
                onText(input.text.toString())
                true
            } else {
                false
            }
        }
    }

    // ---- connectivity

    private fun showWifi() {
        val network = ConnectivityStatus.network(this)
        panel()
            .title("Wi-Fi")
            .message(
                "Estado: ${ConnectivityStatus.wifiText(network)}.\n\n" +
                    "Android no entrega el nombre de la red a aplicaciones sin permiso de ubicación, por eso no se muestra. " +
                    "NOBLEX LAUNCHER nunca cambia tu red: los cambios se hacen en los ajustes oficiales de Android.",
            )
            .positive("Abrir ajustes de Wi-Fi") {
                if (!SystemShortcuts.openWifi(this)) toast("Este televisor no expone los ajustes de Wi-Fi.", long = true)
            }
            .show()
    }

    private fun showBluetooth() {
        val state = ConnectivityStatus.bluetooth()
        panel()
            .title("Bluetooth")
            .message(
                "Adaptador: ${ConnectivityStatus.bluetoothText(state)}.\n\n" +
                    "«Agregar accesorio» abre la pantalla oficial de Android TV que busca mandos, teclados o audio. " +
                    "No se empareja nada sin que lo elijas, y tus dispositivos ya emparejados no se modifican. " +
                    "Para olvidar o revisar dispositivos usa los ajustes de Android.",
            )
            .positive("Agregar accesorio") {
                if (!SystemShortcuts.openBluetooth(this)) toast("Este televisor no expone la configuración Bluetooth.", long = true)
            }
            .neutral("Ajustes de Android") {
                if (!SystemShortcuts.openSettings(this)) toast("No se pudieron abrir los ajustes de Android.", long = true)
            }
            .show()
    }

    private fun showInputDetails(input: TvInputEntry) {
        val message = if (input.passthrough) {
            "Estado informado por Android: ${TvInputRepository.stateLabel(input.state)}.\n\n" +
                "«Cambiar a esta entrada» envía la petición estándar de Android TV a la aplicación de TV del " +
                "sistema. Pulsa INICIO para volver al launcher."
        } else {
            "Es el sintonizador del televisor. Ábrelo con la aplicación de TV del fabricante."
        }
        val builder = panel().title(input.label).message(message)
        if (input.passthrough) {
            builder.positive("Cambiar a esta entrada") {
                if (!tvInputRepository.switchTo(input)) {
                    toast("Este televisor no acepta el cambio de entrada desde aplicaciones.", long = true)
                }
            }
            builder.neutral("Abrir TV") { openTelevisionApp() }
        } else {
            builder.positive("Abrir TV") { openTelevisionApp() }
        }
        builder.negative("Cerrar").show()
    }

    private fun openTelevisionApp() {
        if (!changhongTvAdapter.openTelevisionApp()) toast("No se encontró una aplicación de TV compatible.", long = true)
    }

    // ---- settings

    override fun showSettings() {
        panel().side()
            .title("Ajustes")
            .section("Personalizar")
            .item("Apariencia", "Colores, tarjetas, distribución y animaciones", R.drawable.ic_style) { lookPanels.showAppearance() }
            .item("Fondo de pantalla", "Fondos incluidos, tu imagen y efectos", R.drawable.ic_image) { lookPanels.showWallpaper() }
            .item("Pantalla de inicio", "Saludo, reloj, reposo y atajos", R.drawable.ic_tv) { lookPanels.showHomeScreen() }
            .section("Televisor")
            .item("Rendimiento", "Nivel ${governor.level.label.lowercase()} · ${look.performance.label}", R.drawable.ic_speed) { lookPanels.showPerformance() }
            .item("Imagen y vídeo", "Resolución, HDR y formatos compatibles", R.drawable.ic_input) { lookPanels.showVideo() }
            .section("Aplicaciones")
            .item("Categorías", "Crear, renombrar, ordenar y eliminar", R.drawable.ic_apps) { manageCategories() }
            .item("Aplicaciones ocultas", "Mostrar de nuevo lo que ocultaste", R.drawable.ic_apps) { manageHiddenApps() }
            .section("Sistema")
            .item("Respaldo y migración", "Exportar o importar tus preferencias", R.drawable.ic_update) { showBackup() }
            .item("Centro de actualizaciones", "Versión ${BuildConfig.VERSION_NAME}", R.drawable.ic_update) { showUpdateCenter() }
            .item("Launcher predeterminado", homeRoleSubtitle(), R.drawable.ic_settings) { requestHomeRole() }
            .item("Volver al launcher original", "Cómo restaurar Google TV como inicio", R.drawable.ic_settings) { showRestoreInstructions() }
            .section("Información")
            .item("Ayuda", "Control remoto, atajos y recuperación", R.drawable.ic_info) { showHelp() }
            .item("Acerca de NOBLEX LAUNCHER", icon = R.drawable.ic_info) { showAbout() }
            .show()
    }

    private fun homeRoleSubtitle(): String = when (HomeRole.state(this)) {
        HomeRole.State.HELD -> "NOBLEX ya es el launcher predeterminado"
        HomeRole.State.AVAILABLE -> "Opcional: Android puede ignorarlo según el firmware"
        HomeRole.State.UNSUPPORTED -> "Este televisor no ofrece esta opción"
    }

    private fun requestHomeRole() {
        val state = HomeRole.state(this)
        val intent = HomeRole.requestIntent(this)
        if (intent == null) {
            val text = if (state == HomeRole.State.HELD) {
                "NOBLEX LAUNCHER ya tiene el rol de inicio."
            } else {
                "El firmware de este televisor no ofrece el rol de inicio de Android, por lo que el cambio no puede " +
                    "solicitarse desde la aplicación. Google TV sigue siendo el inicio."
            }
            panel().title("Launcher predeterminado").message(text).noNegative().positive("Cerrar").show()
            return
        }
        try {
            startActivityForResult(intent, REQUEST_HOME_ROLE)
        } catch (error: ActivityNotFoundException) {
            panel().title("Launcher predeterminado")
                .message("Android no incluye la pantalla de solicitud de rol en este televisor. Google TV sigue siendo el inicio.")
                .noNegative().positive("Cerrar").show()
        }
    }

    override fun chooseWallpaper() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        try {
            startActivityForResult(intent, REQUEST_WALLPAPER)
        } catch (error: ActivityNotFoundException) {
            toast("No hay un selector de imágenes disponible en este dispositivo.", long = true)
        }
    }

    override fun showWallpaperDim() {
        val value = text("", 18f, Color.WHITE)
        fun render(progress: Int) { value.text = "Oscurecimiento: $progress %" }
        val slider = SeekBar(this).apply {
            max = LauncherPreferences.MAX_DIM
            progress = preferences.wallpaperDim()
            keyProgressIncrement = 2
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    applyDim(value)
                    render(value)
                }

                override fun onStartTrackingTouch(bar: SeekBar) = Unit

                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        }
        render(slider.progress)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(value)
            addView(slider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
        }
        panel().side()
            .title("Brillo del fondo")
            .message("Solo oscurece la imagen de fondo del launcher para leer mejor; no cambia el brillo del televisor. Usa ◀ ▶ para ajustar.")
            .view(content)
            .positive("Listo") { preferences.setWallpaperDim(slider.progress); applyDim(); lookPanels.showWallpaper() }
            .negative("Cancelar") { lookPanels.showWallpaper() }
            .onDismiss { applyDim() }
            .show()
    }

    private fun manageHiddenApps() {
        val hidden = preferences.hiddenApps()
        val entries = apps.filter { it.packageName in hidden }
        if (entries.isEmpty()) {
            panel().title("Aplicaciones ocultas").message("No hay aplicaciones ocultas.").back { showSettings() }.show()
            return
        }
        val builder = panel().title("Aplicaciones ocultas").message("Elige una para mostrarla de nuevo.")
        entries.forEach { app ->
            builder.item(app.label, "Mostrar de nuevo") {
                preferences.toggleHidden(app.packageName)
                refreshContent("$TAG_APP${app.packageName}")
                toast("${app.label} vuelve a estar visible.")
                manageHiddenApps()
            }
        }
        builder.back { showSettings() }.show()
    }

    // ---- backup

    private fun showBackup() {
        panel()
            .title("Respaldo y migración")
            .message(
                "Guarda favoritos, categorías, orden, aplicaciones ocultas, apariencia, fondo y brillo en un archivo local. " +
                    "Sirve para pasar tus preferencias del paquete de prueba (.debug) a la versión definitiva, " +
                    "porque Android no migra datos entre aplicaciones distintas. El archivo nunca se sube a internet.",
            )
            .item("Exportar preferencias") { exportBackup() }
            .item("Importar desde esta aplicación", "Respaldos guardados por este paquete") { importFromOwnFolder() }
            .item("Importar desde otro archivo…", "Por ejemplo Download/NoblexLauncher") { pickBackupFile() }
            .back { showSettings() }
            .show()
    }

    private fun exportBackup() {
        runOnWorker {
            val result = try {
                Result.success(backupManager.export())
            } catch (error: IOException) {
                Result.failure(error)
            }
            runOnUiThread {
                if (destroyed) return@runOnUiThread
                result.fold(
                    onSuccess = {
                        panel().title("Respaldo guardado")
                            .message(
                                "Archivo: ${it.appFile.name}\nCarpeta de la aplicación: Android/data/$packageName/files/backup/" +
                                    (it.publicLocation?.let { path -> "\nCopia compartida: $path" } ?: ""),
                            )
                            .noNegative().positive("Entendido").show()
                    },
                    onFailure = { toast(it.message ?: "No se pudo exportar.", long = true) },
                )
            }
        }
    }

    private fun importFromOwnFolder() {
        val files = backupManager.availableBackups()
        if (files.isEmpty()) {
            toast("No hay respaldos guardados por esta aplicación.", long = true)
            return
        }
        val builder = panel().title("Elegir respaldo")
        files.take(8).forEach { file ->
            builder.item(file.name, SimpleDateFormat("d/M/yyyy HH:mm", Locale.getDefault()).format(Date(file.lastModified()))) {
                confirmImport { backupManager.import(file) }
            }
        }
        builder.show()
    }

    private fun pickBackupFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        try {
            startActivityForResult(intent, REQUEST_IMPORT)
        } catch (error: ActivityNotFoundException) {
            toast("No hay un selector de archivos disponible en este dispositivo.", long = true)
        }
    }

    private fun confirmImport(restore: () -> Int) {
        panel()
            .title("¿Importar preferencias?")
            .message("Reemplaza tus favoritos, categorías, orden y ajustes actuales por los del respaldo.")
            .positive("Importar") {
                runOnWorker {
                    val result = try {
                        Result.success(restore())
                    } catch (error: IOException) {
                        Result.failure(error)
                    }
                    runOnUiThread {
                        if (destroyed) return@runOnUiThread
                        result.fold(
                            onSuccess = { count ->
                                currentFilter = FILTER_ALL
                                applyLook(preferences.appearance())
                                reloadWallpaper()
                                toast("Preferencias importadas ($count elementos).", long = true)
                            },
                            onFailure = { toast(it.message ?: "No se pudo importar.", long = true) },
                        )
                    }
                }
            }
            .negative("Cancelar")
            .show()
    }

    // ---- updates and about

    private fun showUpdateCenter() {
        panel()
            .title("Centro de actualizaciones")
            .message(
                "Versión instalada: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n\n" +
                    "Solo se aceptan versiones publicadas oficialmente y firmadas con la clave del proyecto. " +
                    "Android te pedirá confirmar cada instalación. Nada se descarga sin que lo pidas aquí.",
            )
            .positive("Buscar actualización") { checkForUpdates() }
            .back { showSettings() }
            .show()
    }

    private fun checkForUpdates() {
        toast("Buscando una versión publicada…")
        UpdateManager.checkLatest(this) { result ->
            runOnUiThread {
                if (destroyed) return@runOnUiThread
                result.fold(
                    onSuccess = ::onReleaseFound,
                    onFailure = { error ->
                        panel().title("Actualizaciones")
                            .message(error.message ?: "No se pudo comprobar la actualización.")
                            .noNegative().positive("Entendido") { showUpdateCenter() }.show()
                    },
                )
            }
        }
    }

    private fun onReleaseFound(release: LauncherRelease) {
        val decision = try {
            UpdatePolicy.decide(release, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toLong())
        } catch (error: IOException) {
            toast(error.message ?: "Actualización rechazada.", long = true)
            return
        }
        if (decision == UpdateDecision.UP_TO_DATE) {
            panel().title("Actualizaciones").message("NOBLEX LAUNCHER está actualizado.")
                .noNegative().positive("Entendido").show()
            return
        }
        panel()
            .title("Actualización ${release.versionName}")
            .message(release.releaseNotes.ifBlank { "Hay una nueva versión disponible." })
            .positive("Descargar e instalar") { startUpdate(release) }
            .negative("Más tarde")
            .show()
    }

    private fun startUpdate(release: LauncherRelease) {
        val progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        val progressDialog = panel()
            .title("Descargando actualización")
            .message("Se verifica el archivo antes de abrir el instalador de Android. Android te pedirá confirmar.")
            .view(progressBar)
            .noNegative()
            .cancelable(false)
            .create()
        progressDialog.show()
        UpdateManager.downloadAndInstall(
            this,
            release,
            onProgress = { progress ->
                runOnUiThread {
                    progressBar.isIndeterminate = progress < 0
                    if (progress >= 0) progressBar.progress = progress
                }
            },
            callback = { installResult ->
                runOnUiThread {
                    if (progressDialog.isShowing) progressDialog.dismiss()
                    installResult.exceptionOrNull()?.let { toast(it.message ?: "No se pudo iniciar la actualización.", long = true) }
                }
            },
        )
    }

    private fun showIntro() {
        panel()
            .title("Bienvenido a NOBLEX LAUNCHER")
            .message(
                "En algunos televisores, como este Noblex, el botón INICIO puede seguir abriendo Google TV: " +
                    "el firmware le da prioridad y NOBLEX no puede cambiarlo.\n\n" +
                    "Para abrir NOBLEX: en Google TV ve a Aplicaciones y elige NOBLEX LAUNCHER " +
                    "(si tu menú lo permite, agrégalo a favoritos o fíjalo). Puedes releer esto en Ajustes → Ayuda.",
            )
            .positive("Entendido") { preferences.setIntroSeen(true) }
            .negative("Recordármelo luego")
            .show()
    }

    private fun showHelp() {
        panel()
            .title("Ayuda")
            .message(
                "• Atajos: MENU organiza la aplicación o categoría enfocada; las teclas 1 a 9 abren tus favoritos; " +
                    "la tecla de búsqueda, o Herramientas → Buscar, encuentra aplicaciones.\n" +
                    "• En los menús, ◀ ▶ cambian un valor y el resultado se ve al instante.\n" +
                    "• Abrir NOBLEX: desde Google TV, Aplicaciones → NOBLEX LAUNCHER. El botón INICIO puede abrir Google TV en este televisor.\n" +
                    "• Volver a Google TV: pulsa INICIO, o usa «Volver al launcher original» en Ajustes.\n" +
                    "• Ver todas las aplicaciones: categoría «Todas» o Herramientas → Aplicaciones instaladas.\n" +
                    "• Si algo falla: Ajustes de Android → Aplicaciones → NOBLEX LAUNCHER → Forzar detención; " +
                    "tus datos se conservan. Para restaurar el inicio original desde un computador: scripts/tv_home.sh restore-google.",
            )
            .positive("Ver bienvenida") { showIntro() }
            .negative("Cerrar")
            .show()
    }

    private fun showAbout() {
        panel()
            .title("NOBLEX LAUNCHER")
            .message(
                "Versión ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n" +
                    "Paquete: $packageName\n" +
                    "Android mínimo: API 28\n\n" +
                    "Candidata a versión. Proyecto independiente; no está afiliado a Noblex, Changhong, Google ni Android TV. " +
                    "Sin anuncios, sin recomendaciones, sin rastreo.",
            )
            .noNegative().positive("Cerrar")
            .show()
    }

    private fun showRestoreInstructions() {
        panel()
            .title("Volver al launcher original")
            .message(
                "NOBLEX LAUNCHER no elimina ni desactiva Google TV. Para que el inicio vuelva a ser Google TV: " +
                    "abre «Ajustes de inicio» y elige Google TV (si tu televisor no lo permite, Ajustes de Android → " +
                    "Aplicaciones → Ver todas → NOBLEX LAUNCHER → Borrar valores predeterminados). " +
                    "Desde un computador también puedes ejecutar scripts/tv_home.sh restore-google.",
            )
            .positive("Abrir ajustes de inicio") {
                if (!SystemShortcuts.openHomeSettings(this) && !SystemShortcuts.openSettings(this)) {
                    toast("No se pudieron abrir los ajustes de Android.", long = true)
                }
            }
            .negative("Cerrar")
            .show()
    }

    // ---- tools

    private class Tool(val id: String, val title: String, val subtitle: String, val icon: Int, val action: () -> Unit)

    private fun tools(): List<Tool> {
        val network = ConnectivityStatus.network(this)
        return listOf(
            Tool("search", "Buscar", "Encontrar una aplicación", R.drawable.ic_search, ::askSearch),
            Tool("look", "Apariencia", "Colores y animaciones", R.drawable.ic_style) { lookPanels.showAppearance() },
            Tool("speed", "Rendimiento", "Nivel ${governor.level.label.lowercase()}", R.drawable.ic_speed) { lookPanels.showPerformance() },
            Tool("wifi", "Wi-Fi", ConnectivityStatus.wifiText(network), R.drawable.ic_wifi, ::showWifi),
            Tool("bluetooth", "Bluetooth", ConnectivityStatus.bluetoothText(ConnectivityStatus.bluetooth()), R.drawable.ic_bluetooth, ::showBluetooth),
            Tool("tv", "TV en vivo", "Aplicación de TV", R.drawable.ic_tv, ::openTelevisionApp),
            Tool("inputs", "Entradas HDMI", "Fuentes de video", R.drawable.ic_input) {
                currentFilter = FILTER_INPUTS
                refreshContent("$TAG_CHIP$FILTER_INPUTS")
            },
            Tool("settings", "Ajustes Android", "Sistema del televisor", R.drawable.ic_settings) {
                if (!SystemShortcuts.openSettings(this)) toast("No se pudieron abrir los ajustes de Android.", long = true)
            },
            Tool("installed", "Aplicaciones", "Administrar instaladas", R.drawable.ic_apps) {
                if (!SystemShortcuts.openInstalledApps(this)) toast("No se pudo abrir la lista de aplicaciones.", long = true)
            },
            Tool("update", "Actualizaciones", "Versión ${BuildConfig.VERSION_NAME}", R.drawable.ic_update, ::showUpdateCenter),
            Tool("about", "Acerca de", "NOBLEX LAUNCHER", R.drawable.ic_info, ::showAbout),
        )
    }

    private fun launchApp(app: LaunchableApp, origin: View? = null) {
        val launchIntent = packageManager.getLaunchIntentForPackage(app.packageName)
            ?: packageManager.getLeanbackLaunchIntentForPackage(app.packageName)
            ?: Intent(Intent.ACTION_MAIN).setComponent(ComponentName(app.packageName, app.activityName))
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            val reveal = origin?.takeIf { budget.animated && governor.level != VisualLevel.ESSENTIAL }
                ?.let { ActivityOptions.makeClipRevealAnimation(it, 0, 0, it.width, it.height).toBundle() }
            startActivity(launchIntent, reveal)
            preferences.recordLaunch(app.packageName)
        } catch (error: ActivityNotFoundException) {
            Toast.makeText(this, "No se pudo abrir ${app.label}.", Toast.LENGTH_LONG).show()
        } catch (error: SecurityException) {
            Toast.makeText(this, "Android no permitió abrir ${app.label}.", Toast.LENGTH_LONG).show()
        }
    }

    // ---------------------------------------------------------------- view helpers

    private fun updateClock() {
        val now = Date()
        val time = SimpleDateFormat(if (look.clock24) "HH:mm" else "h:mm a", Locale.getDefault()).format(now)
        val day = SimpleDateFormat("EEEE, d 'de' MMMM", Locale.getDefault()).format(now)
            .replaceFirstChar { it.titlecase(Locale.getDefault()) }
        clockView.text = time
        dateView.text = day
        idleScreen.render(time, day)
    }

    private fun sectionTitle(title: String): View =
        text(title, 24f, Color.WHITE, bold = true).apply {
            setShadowLayer(6f, 0f, 1f, Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44))
        }

    private fun message(value: String): View =
        text(value, 20f, Color.WHITE).apply {
            setPadding(0, dp(34), 0, dp(34))
            minimumHeight = dp(176)
            setShadowLayer(6f, 0f, 1f, Color.BLACK)
        }

    private fun button(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 16f
            isAllCaps = false
            isFocusable = true
            isClickable = true
            setTextColor(Color.WHITE)
            background = theme.chip()
            stateListAnimator = null
            setOnClickListener { onClick() }
            setOnFocusChangeListener { view, hasFocus ->
                (view as Button).setTextColor(if (hasFocus) theme.ink else Color.WHITE)
            }
        }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER_VERTICAL
        }

    private fun LinearLayout.addView(view: View, marginTop: Int = 0, marginBottom: Int = 0) {
        addView(
            view,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = marginTop
                bottomMargin = marginBottom
            },
        )
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val FILTER_FAVORITES = "Favoritos"
        private const val FILTER_ALL = "Todas"
        private const val FILTER_INPUTS = "Entradas"
        private const val FILTER_TOOLS = "Herramientas"
        private const val FILTER_RECENT = "Recientes"
        private const val TAG_APP = "app:"
        private const val TAG_CHIP = "chip:"
        private const val TAG_INPUT = "input:"
        private const val TAG_TOOL = "tool:"
        private const val TAG_WIFI = "pill:wifi"
        private const val TAG_BLUETOOTH = "pill:bluetooth"
        private const val TAG_SETTINGS = "settings"
        private const val STATUS_DEBOUNCE_MS = 400L
        private const val REQUEST_IMPORT = 1202
        private const val REQUEST_HOME_ROLE = 1203
        private const val FOCUS_FIRST_CARD = "first-card"
        private const val CLOCK_UPDATE_MS = 60_000L
        private const val PACKAGE_CHANGE_DEBOUNCE_MS = 700L
        private const val REQUEST_WALLPAPER = 1201
        private const val CARD_GAP_DP = 14
        private const val LABELED_EXTRA_DP = 68
        private const val PLAIN_EXTRA_DP = 20
        private const val STRIP_PADDING_DP = 6
        private const val GRID_HEIGHT_DP = 296
        private const val NO_KEY = -1
        private const val MAX_STAGGERED = 8
        private const val MAX_RESULTS = 12
        private const val MODE_CONFIRM_MS = 15_000L
        private const val DEPTH_SCALE = 1.06f
        private const val LIVING_SCALE = 1.14f
        private const val LIVING_PERIOD_MS = 45_000L
        private val FOCUS_IN: Interpolator = OvershootInterpolator(1.6f)
        private val FOCUS_OUT: Interpolator = DecelerateInterpolator(1.6f)
    }
}
