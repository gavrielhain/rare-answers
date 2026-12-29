package com.rareanswers.app.live

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.rareanswers.app.core.Box
import com.rareanswers.app.core.ScreenText

data class PageSnapshot(
    val windowId: Int,
    val webBox: Box?,
    val texts: List<ScreenText>,
    /** Address bar text when it is visible, null when unknown. */
    val address: String?,
    /** Short description of the windows on the screen, for the check screen. */
    val windows: List<String> = emptyList(),
)

/** Reads the visible page text of the chosen browser through the accessibility tree. */
class ScreenReader(private val service: AccessibilityService) {

    /** A huge page must not hold up the reading for seconds. */
    private var deadline = 0L

    /** Top of the on-screen keyboard, or null when it is closed. Only window bounds are used. */
    fun keyboardTop(): Int? = service.windows
        .firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        ?.let { w -> Rect().also(w::getBoundsInScreen) }
        ?.takeIf { it.height() > 100 }
        ?.top

    fun read(browser: String, fresh: Boolean): PageSnapshot? {
        if (fresh && Build.VERSION.SDK_INT >= 33) service.clearCache()
        val all = service.windows
        // A browser can have several windows: the page, a toolbar, a dialog. The active one goes first.
        val roots = (listOf(service.rootInActiveWindow) + all.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.map { it.root })
            .filterNotNull().filter { it.packageName == browser }.distinctBy { it.windowId }
        if (roots.isEmpty()) return null
        if (fresh && Build.VERSION.SDK_INT < 33) roots.forEach { it.refresh() }
        val webs = mutableListOf<AccessibilityNodeInfo>()
        roots.forEach { findWebs(it, 0, webs) }
        val out = ArrayList<ScreenText>(64)
        val count = IntArray(1)
        deadline = SystemClock.uptimeMillis() + MAX_MS
        webs.forEach { collect(it, out, count, 0, clickable = false, heading = false) }
        return PageSnapshot(
            windowId = (webs.maxByOrNull { it.box().run { width.toLong() * height } } ?: roots.first()).windowId,
            webBox = webs.map { it.box() }.reduceOrNull(Box::union),
            texts = out,
            address = roots.firstNotNullOfOrNull { address(it, browser) },
            windows = all.map { w ->
                val r = Rect().also(w::getBoundsInScreen)
                "type=${w.type} active=${w.isActive} ${w.root?.packageName} [${r.left},${r.top},${r.right},${r.bottom}]"
            } + "webviews=${webs.size} nodes=${count[0]}",
        )
    }

    private fun address(root: AccessibilityNodeInfo, browser: String): String? {
        for (id in addressIds) {
            val t = root.findAccessibilityNodeInfosByViewId("$browser:id/$id")?.firstOrNull() ?: continue
            if (t.isFocused) return null // The user is typing an address.
            val text = t.text?.toString()?.trim().orEmpty()
            if (text.contains('.') && !text.contains(' ')) return text
        }
        return null
    }

    /** All outermost page views. Frames inside a page are part of its own tree. */
    private fun findWebs(node: AccessibilityNodeInfo, depth: Int, out: MutableList<AccessibilityNodeInfo>) {
        if (isWeb(node)) {
            if (node.isVisibleToUser) out += node
            return
        }
        if (depth > 40) return
        for (i in 0 until node.childCount) findWebs(node.getChild(i) ?: continue, depth + 1, out)
    }

    private fun isWeb(node: AccessibilityNodeInfo) = node.className?.contains("WebView") == true

    private fun collect(
        node: AccessibilityNodeInfo, out: MutableList<ScreenText>, count: IntArray, depth: Int,
        clickable: Boolean, heading: Boolean,
    ) {
        if (count[0]++ > MAX_NODES || depth > 90 || SystemClock.uptimeMillis() > deadline) return
        val visible = node.isVisibleToUser
        if (node.isEditable) {
            if (visible) out += ScreenText("", node.box(), editable = true)
            return // What the user types is never read.
        }
        val box = node.box()
        // Games often listen for taps on the whole page: that does not make every word in it a button.
        val click = clickable || (node.isClickable && !isWeb(node) && box.height < service.resources.displayMetrics.heightPixels / 7)
        val head = heading || node.isHeading
        val own = (node.text?.takeIf { it.isNotBlank() } ?: node.contentDescription)?.toString()?.trim().orEmpty()
        if (own.isNotEmpty() && visible && !isWeb(node)) {
            out += ScreenText(own, box, clickable = click, heading = head)
            return // Children repeat the same text.
        }
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { collect(it, out, count, depth + 1, click, head) }
        }
    }

    private fun AccessibilityNodeInfo.box(): Box {
        val r = Rect()
        getBoundsInScreen(r)
        return Box(r.left, r.top, r.right, r.bottom)
    }

    private companion object {
        const val MAX_NODES = 3000
        const val MAX_MS = 1500L
        val addressIds = listOf(
            "url_bar", "location_bar_edit_text", "mozac_browser_toolbar_url_view", "ADDRESSBAR_URL_BOX", "url_field",
        )
    }
}
