package io.github.alandi123.noblexlauncher

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Launcher-styled modal used for every menu, confirmation and form; replaces stock AlertDialog.
 *
 * Plain items close the panel and run. Toggles and choices change in place, so their effect can be
 * seen live behind a [side] panel.
 */
class PanelDialog(
    private val context: Context,
    private val theme: LauncherTheme,
    private val animationMs: Long = 0L,
    private val rememberedFocus: MutableMap<String, Int> = HashMap(),
) {
    private sealed class Entry(val title: String, val subtitle: String?, val icon: Int)
    private class Section(title: String) : Entry(title, null, 0)
    private class Item(title: String, subtitle: String?, icon: Int, val trailing: String?, val onClick: () -> Unit) : Entry(title, subtitle, icon)

    /** [onStep] receives -1 or +1 and returns the new text for the value column. */
    private class Stepper(title: String, subtitle: String?, icon: Int, val value: String, val arrows: Boolean, val onStep: (Int) -> String) :
        Entry(title, subtitle, icon)

    private class Action(val label: String, val onClick: () -> Unit)
    private class Row(val view: View, val value: TextView?)

    private var title: String? = null
    private var message: String? = null
    private var customView: View? = null
    private val entries = ArrayList<Entry>()
    private var positive: Action? = null
    private var neutral: Action? = null
    private var negative: Action? = Action("Cerrar") {}
    private var cancelable = true
    private var onBack: (() -> Unit)? = null
    private var onDismiss: (() -> Unit)? = null
    private var widthDp = 640
    private var side = false

    fun title(value: String) = apply { title = value }
    fun message(value: String) = apply { message = value }
    fun view(value: View) = apply { customView = value }
    fun section(title: String) = apply { entries += Section(title) }
    fun item(title: String, subtitle: String? = null, icon: Int = 0, trailing: String? = null, onClick: () -> Unit) =
        apply { entries += Item(title, subtitle, icon, trailing, onClick) }

    fun toggle(title: String, subtitle: String? = null, initial: Boolean, onChange: (Boolean) -> Unit) = apply {
        var checked = initial
        fun text() = if (checked) "Sí" else "No"
        entries += Stepper(title, subtitle, 0, text(), arrows = false) {
            checked = !checked
            onChange(checked)
            text()
        }
    }

    fun <T : Choice> choice(title: String, subtitle: String? = null, options: List<T>, initial: T, onChange: (T) -> Unit) = apply {
        var index = options.indexOf(initial).coerceAtLeast(0)
        entries += Stepper(title, subtitle, 0, options[index].label, arrows = true) { step ->
            index = (index + step + options.size) % options.size
            onChange(options[index])
            options[index].label
        }
    }

    fun positive(label: String, onClick: () -> Unit = {}) = apply { positive = Action(label, onClick) }
    fun neutral(label: String, onClick: () -> Unit = {}) = apply { neutral = Action(label, onClick) }
    fun negative(label: String, onClick: () -> Unit = {}) = apply { negative = Action(label, onClick) }
    fun noNegative() = apply { negative = null }
    fun cancelable(value: Boolean) = apply { cancelable = value }

    /** "Volver" button and the remote's BACK key both return to the parent menu. */
    fun back(onClick: () -> Unit) = apply { negative = Action("Volver", onClick); onBack = onClick }
    fun onDismiss(block: () -> Unit) = apply { onDismiss = block }
    fun width(dp: Int) = apply { widthDp = dp }

    /** Full-height panel at the right edge; leaves the launcher visible for live previews. */
    fun side() = apply { side = true }

    fun create(): Dialog {
        val dialog = Dialog(context, R.style.PanelDialog)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCancelable(cancelable)
        dialog.setCanceledOnTouchOutside(cancelable)

        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = theme.panel(side)
            setPadding(dp(if (side) 26 else 32), dp(26), dp(if (side) 26 else 32), dp(22))
        }
        title?.let {
            panel.addView(label(it, 26f, Color.WHITE, bold = true), LinearLayout.LayoutParams(MATCH, WRAP).apply {
                bottomMargin = dp(10)
            })
        }
        message?.let {
            panel.addView(label(it, if (side) 16f else 18f, Color.rgb(214, 226, 222)), LinearLayout.LayoutParams(MATCH, WRAP).apply {
                bottomMargin = dp(12)
            })
        }

        var firstFocus: View? = null
        val remembered = title?.let(rememberedFocus::get)
        val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        entries.forEachIndexed { index, entry ->
            if (entry is Section) {
                body.addView(
                    label(entry.title.uppercase(), 13f, theme.accent, bold = true).apply { letterSpacing = 0.08f },
                    LinearLayout.LayoutParams(MATCH, WRAP).apply {
                        topMargin = dp(if (index == 0) 0 else 10)
                        bottomMargin = dp(8)
                        marginStart = dp(6)
                    },
                )
                return@forEachIndexed
            }
            val row = entryRow(entry)
            val view = row.view
            when (entry) {
                is Item -> view.setOnClickListener {
                    title?.let { name -> rememberedFocus[name] = index }
                    dialog.dismiss()
                    entry.onClick()
                }
                is Stepper -> bindStepper(entry, row)
                is Section -> Unit
            }
            if (firstFocus == null || index == remembered) firstFocus = view
            body.addView(view, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) })
        }
        customView?.let { body.addView(it, LinearLayout.LayoutParams(MATCH, WRAP)) }
        if (body.childCount > 0) {
            val scroll = BoundedScrollView(context, if (side) Int.MAX_VALUE shr 2 else dp(MAX_BODY_DP)).apply {
                isVerticalScrollBarEnabled = false
                setFadingEdgeLength(dp(56))
                addView(body)
            }
            panel.addView(scroll, if (side) LinearLayout.LayoutParams(MATCH, 0, 1f) else LinearLayout.LayoutParams(MATCH, WRAP))
        } else if (side) {
            panel.addView(View(context), LinearLayout.LayoutParams(MATCH, 0, 1f))
        }

        val buttons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        listOfNotNull(neutral, negative, positive).forEach { action ->
            val button = actionButton(action.label) { dialog.dismiss(); action.onClick() }
            button.id = View.generateViewId()
            if (action === positive) customView?.takeIf { it.isFocusable }?.nextFocusDownId = button.id
            if (action === positive && entries.isEmpty() && customView == null) firstFocus = button
            else if (firstFocus == null && action === negative) firstFocus = button
            buttons.addView(button, LinearLayout.LayoutParams(WRAP, dp(48)).apply { marginStart = dp(12) })
        }
        if (buttons.childCount > 0) {
            panel.addView(buttons, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(16) })
        }

        dialog.setContentView(panel)
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            // The framework's floating dialog insets would leave a gap at the screen edge.
            decorView.setPadding(0, 0, 0, 0)
            if (side) {
                setGravity(Gravity.END)
                setLayout(dp(SIDE_WIDTH_DP), WindowManager.LayoutParams.MATCH_PARENT)
            } else {
                setLayout(dp(widthDp), WindowManager.LayoutParams.WRAP_CONTENT)
            }
            setDimAmount(if (side) 0.2f else 0.6f)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN)
        }
        onBack?.let { callback -> dialog.setOnCancelListener { callback() } }
        onDismiss?.let { callback -> dialog.setOnDismissListener { callback() } }
        val entry = customView?.takeIf { it.isFocusable }
        if (animationMs > 0L) prepareEntrance(panel)
        dialog.setOnShowListener {
            (entry ?: firstFocus)?.requestFocus()
            if (animationMs > 0L) {
                panel.animate().alpha(1f).translationX(0f).translationY(0f)
                    .setDuration(animationMs).setInterpolator(DecelerateInterpolator(1.8f)).withLayer()
            }
        }
        return dialog
    }

    fun show(): Dialog = create().also { it.show() }

    private fun prepareEntrance(panel: View) {
        panel.alpha = 0f
        if (side) panel.translationX = dp(48).toFloat() else panel.translationY = dp(18).toFloat()
    }

    private fun bindStepper(entry: Stepper, row: Row) {
        fun step(direction: Int) {
            val text = entry.onStep(direction)
            row.value?.text = decorate(entry, text)
            row.view.contentDescription = "${entry.title}: $text"
        }
        row.view.setOnClickListener { step(1) }
        if (entry.arrows) {
            row.view.setOnKeyListener { _, keyCode, event ->
                if (keyCode != KeyEvent.KEYCODE_DPAD_LEFT && keyCode != KeyEvent.KEYCODE_DPAD_RIGHT) return@setOnKeyListener false
                if (event.action == KeyEvent.ACTION_DOWN) step(if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1)
                true
            }
        }
    }

    private fun decorate(entry: Stepper, value: String) = if (entry.arrows) "‹  $value  ›" else value

    private fun entryRow(entry: Entry): Row {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            isFocusable = true
            isClickable = true
            background = theme.panelItem()
            setPadding(dp(18), dp(10), dp(18), dp(10))
        }
        val icon = if (entry.icon != 0) {
            ImageView(context).apply {
                setImageResource(entry.icon)
                imageTintList = ColorStateList.valueOf(theme.accent)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }.also { row.addView(it, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(16) }) }
        } else {
            null
        }
        val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val titleView = label(entry.title, 18f, Color.WHITE, bold = true).also(texts::addView)
        val subtitleView = entry.subtitle?.let { label(it, 14f, SOFT_TEXT) }?.also(texts::addView)
        row.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f))
        val valueText = when (entry) {
            is Stepper -> decorate(entry, entry.value)
            is Item -> entry.trailing
            is Section -> null
        }
        val valueView = valueText?.let { label(it, 16f, theme.accent, bold = true) }?.also {
            it.gravity = Gravity.END
            row.addView(it, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(14) })
        }
        row.contentDescription = when (entry) {
            is Stepper -> listOfNotNull("${entry.title}: ${entry.value}", entry.subtitle).joinToString(". ")
            else -> listOfNotNull(entry.title, entry.subtitle, valueText).joinToString(". ")
        }
        row.setOnFocusChangeListener { _, focused ->
            titleView.setTextColor(if (focused) theme.ink else Color.WHITE)
            subtitleView?.setTextColor(if (focused) theme.softInk else SOFT_TEXT)
            valueView?.setTextColor(if (focused) theme.ink else theme.accent)
            icon?.imageTintList = ColorStateList.valueOf(if (focused) theme.ink else theme.accent)
        }
        return Row(row, valueView)
    }

    private fun actionButton(text: String, onClick: () -> Unit) = Button(context).apply {
        this.text = text
        textSize = 17f
        isAllCaps = false
        setTextColor(Color.WHITE)
        background = theme.chip()
        stateListAnimator = null
        minWidth = dp(120)
        setPadding(dp(22), 0, dp(22), 0)
        setOnClickListener { onClick() }
        setOnFocusChangeListener { view, focused -> (view as Button).setTextColor(if (focused) theme.ink else Color.WHITE) }
    }

    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()

    private class BoundedScrollView(context: Context, private val maxHeight: Int) : ScrollView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                return
            }
            val available = MeasureSpec.getSize(heightMeasureSpec).takeIf { MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED }
            val limit = minOf(maxHeight, available ?: maxHeight)
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
        }
    }

    companion object {
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private const val MAX_BODY_DP = 280
        private const val SIDE_WIDTH_DP = 460
        private val SOFT_TEXT = Color.rgb(200, 213, 209)
    }
}
