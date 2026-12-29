package com.rareanswers.app.live

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Build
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

    /** Top of the on-screen keyboard, or null when it is closed. Only window bounds are used. */
    fun keyboardTop(): Int? = service.windows
        .firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        ?.let { w -> Rect().also(w::getBoundsInScreen) }
        ?.takeIf { it.height() > 100 }
        ?.top

    fun read(browser: String, fresh: Boolean): PageSnapshot? {
        if (fresh && Build.VERSION.SDK_INT >= 33) service.clearCache()
        val root = service.rootInActiveWindow?.takeIf { it.packageName == browser }
            ?: service.windows.asSequence()
                .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                .mapNotNull { it.root }
                .firstOrNull { it.packageName == browser }
            ?: return null
        if (fresh && Build.VERSION.SDK_INT < 33) root.refresh()
        return PageSnapshot(
            windowId = root.windowId,
            webBox = null,
            texts = emptyList(),
            address = address(root, browser),
            windows = service.windows.map { w ->
                val r = Rect().also(w::getBoundsInScreen)
                "type=${w.type} active=${w.isActive} ${w.root?.packageName} [${r.left},${r.top},${r.right},${r.bottom}]"
            },
        ).let { base ->
            val out = ArrayList<ScreenText>(64)
            val web = findWeb(root, 0)
            if (web != null) collect(web, out, IntArray(1), 0, clickable = false, heading = false)
            base.copy(webBox = web?.box(), texts = out)
        }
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

    private fun findWeb(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
        if (node.className == "android.webkit.WebView" && node.isVisibleToUser) return node
        if (depth > 25) return null
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findWeb(child, depth + 1)?.let { return it }
        }
        return null
    }

    private fun collect(
        node: AccessibilityNodeInfo, out: MutableList<ScreenText>, count: IntArray, depth: Int,
        clickable: Boolean, heading: Boolean,
    ) {
        if (count[0]++ > MAX_NODES || depth > 60) return
        val click = clickable || (node.isClickable && node.className != "android.webkit.WebView")
        val head = heading || node.isHeading
        val visible = node.isVisibleToUser
        if (node.isEditable) {
            if (visible) out += ScreenText("", node.box(), editable = true)
            return // What the user types is never read.
        }
        val own = (node.text ?: node.contentDescription)?.toString()?.trim().orEmpty()
        if (own.isNotEmpty() && visible && node.className != "android.webkit.WebView") {
            out += ScreenText(own, node.box(), clickable = click, heading = head)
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
        const val MAX_NODES = 1500
        val addressIds = listOf(
            "url_bar", "location_bar_edit_text", "mozac_browser_toolbar_url_view", "ADDRESSBAR_URL_BOX", "url_field",
        )
    }
}
