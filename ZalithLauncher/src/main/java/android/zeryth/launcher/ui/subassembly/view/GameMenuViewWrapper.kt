package android.zeryth.launcher.ui.subassembly.view

import android.app.Activity
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton

/**
 * Minimal shim for the ZL1 editor activity: a floating, draggable menu button
 * in the decor view that forwards taps to [listener]. The ZL1 original rides
 * on floatingx for a draggable game-ball; the editor only needs the button
 * that opens its navigation drawer, here made free-draggable in-window.
 */
class GameMenuViewWrapper(
    private val activity: Activity,
    private val listener: View.OnClickListener,
    private val showInfo: Boolean
) {

    private val button: ImageButton = ImageButton(activity).apply {
        val density = resources.displayMetrics.density
        val sizePx = (48 * density).toInt()
        setImageResource(android.R.drawable.ic_menu_more)
        setBackgroundResource(android.R.drawable.menuitem_background)
        setPadding((12 * density).toInt(), (12 * density).toInt(), (12 * density).toInt(), (12 * density).toInt())
        layoutParams = FrameLayout.LayoutParams(
            sizePx,
            sizePx,
            Gravity.END or Gravity.TOP
        ).apply {
            topMargin = (12 * density).toInt() + activity.resources.getIdentifier("status_bar_height", "dimen", "android").let {
                if (it != 0) activity.resources.getDimensionPixelSize(it) else 0
            }
            rightMargin = (12 * density).toInt()
        }
        visibility = View.GONE
    }

    init {
        val slop = ViewConfiguration.get(activity).scaledTouchSlop
        var downRawX = 0f
        var downRawY = 0f
        var downLeft = 0
        var downTop = 0
        var dragged = false

        button.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    downLeft = v.left
                    downTop = v.top
                    dragged = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragged && dx * dx + dy * dy > slop * slop) dragged = true
                    if (dragged) {
                        val parentWidth = v.rootView.width.takeIf { it > 0 } ?: v.resources.displayMetrics.widthPixels
                        val parentHeight = v.rootView.height.takeIf { it > 0 } ?: v.resources.displayMetrics.heightPixels
                        val lp = v.layoutParams as FrameLayout.LayoutParams
                        lp.gravity = Gravity.START or Gravity.TOP
                        lp.leftMargin = (downLeft + dx).toInt().coerceIn(0, (parentWidth - v.width).coerceAtLeast(0))
                        lp.topMargin = (downTop + dy).toInt().coerceIn(0, (parentHeight - v.height).coerceAtLeast(0))
                        v.layoutParams = lp
                        true
                    } else {
                        false
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragged) listener.onClick(v)
                    dragged = false
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    dragged = false
                    true
                }
                else -> false
            }
        }
    }

    fun setVisibility(visible: Boolean) {
        val decor = activity.window?.decorView as? ViewGroup ?: return
        if (visible) {
            if (button.parent == null) decor.addView(button)
            button.visibility = View.VISIBLE
        } else {
            button.visibility = View.GONE
        }
    }
}
