package android.zeryth.launcher.ui.subassembly.view

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton

/**
 * Minimal shim for the ZL1 editor activity: a floating menu button in the
 * decor view that forwards clicks to [listener]. The ZL1 original rides on
 * floatingx/taptargetview for a draggable game-ball; the editor only needs
 * the toggle button that opens its navigation drawer.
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
        setOnClickListener(listener)
        layoutParams = FrameLayout.LayoutParams(
            sizePx,
            sizePx,
            Gravity.END or Gravity.TOP
        ).apply {
            topMargin = (12 * density).toInt()
            rightMargin = (12 * density).toInt()
        }
    }

    init {
        button.visibility = View.GONE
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
