package com.rareanswers.app.live

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.provider.Settings
import android.view.Display
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.rareanswers.app.App
import com.rareanswers.app.core.Box
import com.rareanswers.app.core.HebrewText
import com.rareanswers.app.core.PanelPlacer
import com.rareanswers.app.core.PanelSize
import com.rareanswers.app.core.Placement
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Owns the floating windows: the bubble, the panel and the area picker. Main thread only. */
class OverlayController(
    private val service: Context,
    private val scope: CoroutineScope,
    private val onReread: () -> Unit,
    private val onTurnOff: () -> Unit,
    /** The system refused to show a window, normally because the permission was taken away. */
    private val onBroken: () -> Unit,
) : LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry

    private val context: Context = service
        .createDisplayContext(service.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY))
        .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
    private val wm = context.getSystemService(WindowManager::class.java)
    private val density get() = context.resources.displayMetrics.density

    val open = MutableStateFlow(false)
    val size = MutableStateFlow(PanelSize.FULL)
    val typing = MutableStateFlow(false)

    private val bubblePx get() = dp(BUBBLE_DP)
    private var bubble: DragFrame? = null
    private var panel: DragFrame? = null
    private var picker: DragFrame? = null
    private val bubbleParams = params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT)
    private val panelParams = params(0, 0)

    private var important: List<Box> = emptyList()
    private var keyboard: Int? = null
    private var browserVisible = true
    private var placement: Placement? = null
    private var draggedTop: Int? = null
    private var watcher: Job? = null

    /** Returns false when the overlay permission is missing. */
    fun show(): Boolean {
        if (!Settings.canDrawOverlays(service)) return false
        saved.performRestore(null)
        registry.currentState = Lifecycle.State.RESUMED
        dock(right = App.prefs.bubbleX > 0)
        bubbleParams.y = App.prefs.bubbleY.takeIf { it >= 0 } ?: (screenBox().height / 5)
        val b = view({ _, _ -> true }, ::dragBubble, ::dropBubble) { BubbleUi(this) }
        if (!safe { wm.addView(b, bubbleParams) }) return false
        bubble = b
        // A new question opens the panel by itself.
        watcher = scope.launch {
            LiveHub.reading.map { it.question?.let(HebrewText::normalize) }.distinctUntilChanged()
                .collect { if (it != null) openPanel() }
        }
        return true
    }

    fun hide() {
        watcher?.cancel()
        watcher = null
        listOfNotNull(bubble, panel, picker).forEach { v -> runCatching { wm.removeViewImmediate(v) } }
        bubble = null
        panel = null
        picker = null
        if (registry.currentState != Lifecycle.State.INITIALIZED) registry.currentState = Lifecycle.State.DESTROYED
    }

    fun screenBox(): Box = wm.maximumWindowMetrics.bounds.run { Box(left, top, right, bottom) }

    /** Where our own windows are right now. */
    fun ownBoxes(): List<Box> = listOfNotNull(bubble, panel, picker).filter { it.visibility == View.VISIBLE && it.width > 0 }.map { v ->
        val at = IntArray(2).also(v::getLocationOnScreen)
        Box(at[0], at[1], at[0] + v.width, at[1] + v.height)
    }

    /** Makes our windows transparent for the moment of a screenshot. */
    fun setHidden(on: Boolean) = listOfNotNull(bubble, panel).forEach { it.alpha = if (on) 0f else 1f }

    private fun usable(): IntRange {
        val m = wm.maximumWindowMetrics
        val bars = m.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
        )
        val bottom = minOf(m.bounds.bottom - bars.bottom, keyboard ?: Int.MAX_VALUE)
        return (m.bounds.top + bars.top)..bottom
    }

    /** Called after every read with the areas that must stay visible. */
    fun layout(important: List<Box>, keyboardTop: Int?, browserVisible: Boolean) {
        this.important = important
        this.keyboard = keyboardTop
        this.browserVisible = browserVisible
        relayout()
    }

    /** The phone was turned: old positions mean nothing now. */
    fun screenChanged() {
        if (bubble == null) return
        closePicker()
        draggedTop = null
        placement = null
        important = emptyList()
        relayout()
    }

    fun openPanel() {
        open.value = true
        relayout()
    }

    fun closePanel() {
        setTyping(false)
        open.value = false
        relayout()
    }

    fun reread() = onReread()

    fun turnOff() = onTurnOff()

    private fun relayout() {
        val b = bubble ?: return
        val range = usable()
        val show = open.value && browserVisible && picker == null
        placement = if (!show) null else {
            PanelPlacer.place(
                range.first, range.last,
                // While the user types a question by hand the page behind does not matter.
                avoid = if (typing.value) emptyList() else important,
                heights = PanelSize.entries.associateWith { dp(heightDp(it)) },
                margin = dp(6), preferredTop = draggedTop, current = placement,
            )
        }
        val p = placement
        if (p == null) {
            panel?.visibility = View.GONE
        } else {
            size.value = p.size
            val s = screenBox()
            panelParams.width = minOf(s.width - dp(12), dp(560))
            panelParams.height = dp(heightDp(p.size))
            panelParams.x = s.left + (s.width - panelParams.width) / 2
            panelParams.y = p.top
            val v = panel
            if (v == null) {
                // Dragged by its top line only, so that taps and typing are never mistaken for a drag.
                val made = view({ _, y -> !typing.value && y < dp(HANDLE_DP) }, { _, dy -> dragPanel(dy) }, {}) { PanelUi(this) }
                if (safe { wm.addView(made, panelParams) }) panel = made
            } else {
                v.visibility = View.VISIBLE
                safe { wm.updateViewLayout(v, panelParams) }
            }
        }
        b.visibility = if (p != null || picker != null) View.GONE else View.VISIBLE
        if (p == null) placeBubble(range)
    }

    private fun placeBubble(range: IntRange) {
        val s = screenBox()
        val width = bubble?.width?.takeIf { it > 0 } ?: dp(180)
        val left = if (onRight()) s.right - bubbleParams.x - width else bubbleParams.x
        val onPath = important.filter { it.left < left + width && it.right > left }
        val want = App.prefs.bubbleY.takeIf { it >= 0 } ?: (s.height / 5)
        val spot = PanelPlacer.place(
            range.first, range.last, onPath, PanelSize.entries.associateWith { bubblePx }, dp(4), preferredTop = want,
        ) ?: return
        if (spot.top != bubbleParams.y) {
            bubbleParams.y = spot.top
            bubble?.let { safe { wm.updateViewLayout(it, bubbleParams) } }
        }
    }

    private fun onRight() = bubbleParams.gravity and Gravity.HORIZONTAL_GRAVITY_MASK == Gravity.RIGHT

    /** The bubble grows and shrinks with its text, so it hangs on the nearest side of the screen. */
    private fun dock(right: Boolean) {
        bubbleParams.gravity = Gravity.TOP or if (right) Gravity.RIGHT else Gravity.LEFT
        bubbleParams.x = 0
    }

    private fun dragBubble(dx: Float, dy: Float) {
        val b = bubble ?: return
        val s = screenBox()
        val along = if (onRight()) -dx else dx
        bubbleParams.x = (bubbleParams.x + along.roundToInt()).coerceIn(0, maxOf(0, s.width - b.width))
        bubbleParams.y = (bubbleParams.y + dy.roundToInt()).coerceIn(0, maxOf(0, s.height - bubblePx))
        safe { wm.updateViewLayout(b, bubbleParams) }
    }

    private fun dropBubble() {
        val b = bubble ?: return
        val center = bubbleParams.x + b.width / 2
        val right = if (onRight()) center < screenBox().width / 2 else center > screenBox().width / 2
        dock(right)
        App.prefs.bubbleX = if (right) 1 else 0
        App.prefs.bubbleY = bubbleParams.y
        safe { wm.updateViewLayout(b, bubbleParams) }
        placeBubble(usable())
    }

    private fun dragPanel(dy: Float) {
        draggedTop = (draggedTop ?: panelParams.y) + dy.roundToInt()
        relayout()
    }

    /** The panel takes focus only while the user types a question by hand. */
    fun setTyping(on: Boolean) {
        if (typing.value == on) return
        typing.value = on
        val f = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        panelParams.flags = if (on) panelParams.flags and f.inv() else panelParams.flags or f
        panel?.let { safe { wm.updateViewLayout(it, panelParams) } }
        relayout()
    }

    /** A question typed by the user, for when reading fails. */
    fun submitTyped(text: String) {
        setTyping(false)
        if (text.isBlank()) return
        LiveHub.reading.value = Reading(ReadStatus.OK, text.trim(), Source.MANUAL)
        App.session.ask(text.trim())
    }

    fun copy(text: String) {
        service.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("answer", text))
    }

    fun pickRegion() {
        if (picker != null) return
        val s = screenBox()
        val made = view({ _, _ -> false }, { _, _ -> }, {}) {
            RegionPickerUi(
                onDone = { box ->
                    App.prefs.setRegion(
                        Box(
                            box.left * 1000 / s.width, box.top * 1000 / s.height,
                            box.right * 1000 / s.width, box.bottom * 1000 / s.height,
                        ),
                        landscape = s.width > s.height,
                    )
                    closePicker()
                    onReread()
                },
                onClear = {
                    App.prefs.setRegion(null)
                    closePicker()
                    onReread()
                },
                onCancel = ::closePicker,
            )
        }
        if (safe { wm.addView(made, params(s.width, s.height)) }) picker = made
        relayout()
    }

    private fun closePicker() {
        picker?.let { runCatching { wm.removeView(it) } } ?: return
        picker = null
        relayout()
    }

    /** Window calls fail when the permission is taken away in the middle; that must not crash the browser session. */
    private fun safe(action: () -> Unit): Boolean = try {
        action()
        true
    } catch (e: RuntimeException) {
        Log.w("RareAnswers", "window refused", e)
        scope.launch { onBroken() }
        false
    }

    private fun view(
        handle: (Float, Float) -> Boolean, onDrag: (Float, Float) -> Unit, onDrop: () -> Unit, content: @Composable () -> Unit,
    ) = DragFrame(context, handle, onDrag, onDrop).apply {
        setViewTreeLifecycleOwner(this@OverlayController)
        setViewTreeSavedStateRegistryOwner(this@OverlayController)
        addView(
            ComposeView(context).apply {
                setContent {
                    // The panel has fixed heights, so very large system fonts are limited here.
                    val d = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(d.density, d.fontScale.coerceAtMost(1.1f)), content = content)
                }
            },
        )
    }

    private fun params(w: Int, h: Int) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        fitInsetsTypes = 0 // Same coordinates as the accessibility boxes.
        title = "RareAnswers"
    }

    private fun dp(v: Int) = (v * density).toInt()

    companion object {
        const val BUBBLE_DP = 48

        /** Height of the top line, by which the panel is dragged. */
        const val HANDLE_DP = 38

        fun heightDp(size: PanelSize) = when (size) {
            PanelSize.FULL -> 332
            PanelSize.COMPACT -> 194
            PanelSize.SMALL -> 146
            PanelSize.MINI -> 62
        }
    }
}
