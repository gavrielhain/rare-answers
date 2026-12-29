package com.rareanswers.app.live

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.hypot

/**
 * Root of a floating window that the user can drag. Works with screen coordinates: positions inside
 * the window move together with it, which made dragging slow and jumpy.
 */
@SuppressLint("ViewConstructor")
class DragFrame(
    context: Context,
    /** Whether a touch that starts here may drag the window. */
    private val handle: (Float, Float) -> Boolean,
    private val onDrag: (Float, Float) -> Unit,
    private val onDrop: () -> Unit,
) : FrameLayout(context) {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var x0 = 0f
    private var y0 = 0f
    private var allowed = false
    private var dragging = false

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x0 = e.rawX
                y0 = e.rawY
                dragging = false
                allowed = handle(e.x, e.y)
            }
            MotionEvent.ACTION_MOVE -> if (allowed && hypot(e.rawX - x0, e.rawY - y0) > slop) {
                dragging = true
                x0 = e.rawX
                y0 = e.rawY
                return true
            }
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!dragging) return super.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                onDrag(e.rawX - x0, e.rawY - y0)
                x0 = e.rawX
                y0 = e.rawY
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                onDrop()
            }
        }
        return true
    }
}
