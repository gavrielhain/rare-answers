package com.rareanswers.app.live

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.provider.Settings
import android.view.Display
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

/** Owns the floating windows: the bubble, the panel and the area picker. Main thread only. */
class OverlayController(
    private val service: Context,
    private val scope: CoroutineScope,
    private val onReread: () -> Unit,
    private val onTurnOff: () -> Unit,
) : LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry

    private val context: Context = service
        .createDisplayContext(service.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY))
        .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
    private val wm = context.getSystemService(WindowManager::class.java)
    private val density = context.resources.displayMetrics.density

    val open = MutableStateFlow(false)
    val size = MutableStateFlow(PanelSize.FULL)
    val typing = MutableStateFlow(false)

    private val bubblePx = dp(BUBBLE_DP)
    private var bubble: ComposeView? = null
    private var panel: ComposeView? = null
    private var picker: ComposeView? = null
    private val bubbleParams = params(bubblePx, bubblePx)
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
        val s = screenBox()
        bubbleParams.x = if (App.prefs.bubbleX > 0) s.right - bubblePx else 0
        bubbleParams.y = App.prefs.bubbleY.takeIf { it >= 0 } ?: (s.height / 5)
        bubble = view { BubbleUi(this) }.also { wm.addView(it, bubbleParams) }
        // A new question opens the panel by itself.
        watcher = scope.launch {
            LiveHub.reading.map { it.question?.let(HebrewText::normalize) }.distinctUntilChanged()
                .collect { if (it != null) openPanel() }
        }
        return true
    }

    fun hide() {
        watcher?.cancel()
        listOfNotNull(bubble, panel, picker).forEach { runCatching { wm.removeViewImmediate(it) } }
        bubble = null
        panel = null
        picker = null
        if (registry.currentState != Lifecycle.State.INITIALIZED) registry.currentState = Lifecycle.State.DESTROYED
    }

    fun screenBox(): Box = wm.maximumWindowMetrics.bounds.run { Box(left, top, right, bottom) }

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
                panel = view { PanelUi(this) }.also { wm.addView(it, panelParams) }
            } else {
                v.visibility = View.VISIBLE
                wm.updateViewLayout(v, panelParams)
            }
        }
        b.visibility = if (p != null || picker != null) View.GONE else View.VISIBLE
        if (p == null) placeBubble(range)
    }

    private fun placeBubble(range: IntRange) {
        val s = screenBox()
        val onPath = important.filter { it.left < bubbleParams.x + bubblePx && it.right > bubbleParams.x }
        val want = App.prefs.bubbleY.takeIf { it >= 0 } ?: (s.height / 5)
        val spot = PanelPlacer.place(
            range.first, range.last, onPath, PanelSize.entries.associateWith { bubblePx }, dp(4), preferredTop = want,
        ) ?: return
        if (spot.top != bubbleParams.y) {
            bubbleParams.y = spot.top
            bubble?.let { wm.updateViewLayout(it, bubbleParams) }
        }
    }

    fun dragBubble(dx: Float, dy: Float) {
        val s = screenBox()
        bubbleParams.x = (bubbleParams.x + dx.toInt()).coerceIn(0, s.right - bubblePx)
        bubbleParams.y = (bubbleParams.y + dy.toInt()).coerceIn(0, s.bottom - bubblePx)
        bubble?.let { wm.updateViewLayout(it, bubbleParams) }
    }

    fun dropBubble() {
        val s = screenBox()
        val right = bubbleParams.x + bubblePx / 2 > s.centerX
        bubbleParams.x = if (right) s.right - bubblePx else 0
        App.prefs.bubbleX = if (right) 1 else 0
        App.prefs.bubbleY = bubbleParams.y
        bubble?.let { wm.updateViewLayout(it, bubbleParams) }
        placeBubble(usable())
    }

    private var dragY = 0f

    fun startPanelDrag() {
        dragY = panelParams.y.toFloat()
    }

    fun dragPanel(dy: Float) {
        dragY += dy
        draggedTop = dragY.toInt()
        relayout()
    }

    /** The panel takes focus only while the user types a question by hand. */
    fun setTyping(on: Boolean) {
        if (typing.value == on) return
        typing.value = on
        val f = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        panelParams.flags = if (on) panelParams.flags and f.inv() else panelParams.flags or f
        panel?.let { wm.updateViewLayout(it, panelParams) }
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
        picker = view {
            RegionPickerUi(
                onDone = { box ->
                    App.prefs.setRegion(
                        Box(
                            box.left * 1000 / s.width, box.top * 1000 / s.height,
                            box.right * 1000 / s.width, box.bottom * 1000 / s.height,
                        ),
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
        }.also { wm.addView(it, params(s.width, s.height)) }
        relayout()
    }

    private fun closePicker() {
        picker?.let { wm.removeView(it) }
        picker = null
        relayout()
    }

    private fun view(content: @Composable () -> Unit) = ComposeView(context).apply {
        setViewTreeLifecycleOwner(this@OverlayController)
        setViewTreeSavedStateRegistryOwner(this@OverlayController)
        setContent {
            // The panel has fixed heights, so very large system fonts are limited here.
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, d.fontScale.coerceAtMost(1.1f)), content = content)
        }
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
        const val BUBBLE_DP = 52

        fun heightDp(size: PanelSize) = when (size) {
            PanelSize.FULL -> 282
            PanelSize.COMPACT -> 146
            PanelSize.MINI -> 60
        }
    }
}
