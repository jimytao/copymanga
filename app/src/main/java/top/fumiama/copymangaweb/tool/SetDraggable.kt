package top.fumiama.copymangaweb.tool

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs

/**
 * 拖动 [handle] 时移动 [moved]。用 translation 而非 layout()，
 * 这样父布局重新布局（进度条、下载按钮显隐）后位置不会被还原。
 */
class SetDraggable {
    @SuppressLint("ClickableViewAccessibility")
    fun onto(handle: View, moved: View = handle) {
        val slop = ViewConfiguration.get(handle.context).scaledTouchSlop
        var lastX = 0f
        var lastY = 0f
        var firstX = 0f
        var firstY = 0f
        var dragging = false
        handle.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    firstX = event.rawX
                    firstY = event.rawY
                    lastX = firstX
                    lastY = firstY
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && (abs(event.rawX - firstX) > slop || abs(event.rawY - firstY) > slop)) {
                        dragging = true
                        v.isPressed = false
                        v.cancelLongPress()
                    }
                    if (dragging) {
                        moveTo(moved, moved.translationX + event.rawX - lastX, moved.translationY + event.rawY - lastY)
                    }
                    lastX = event.rawX
                    lastY = event.rawY
                }
            }
            dragging    // 未越过触摸阈值视为点击，交还给按钮自身处理
        }
        // 按钮组变高或屏幕旋转后，保证仍在可视范围内
        moved.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            moveTo(view, view.translationX, view.translationY)
        }
    }

    private fun moveTo(view: View, x: Float, y: Float) {
        val parent = view.parent as? View ?: return
        view.translationX = clamp(x, -view.left, parent.width - view.right)
        view.translationY = clamp(y, -view.top, parent.height - view.bottom)
    }

    private fun clamp(value: Float, min: Int, max: Int): Float =
        value.coerceIn(min.toFloat(), maxOf(min, max).toFloat())
}
