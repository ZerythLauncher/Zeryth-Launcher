package android.zeryth.launcher.feature.background

import android.content.Context
import android.widget.ImageView

/**
 * Minimal shim for ZL1-ported activities. The ZL2-based app renders its
 * background in Compose; the editor activity's background view simply shows
 * the window background.
 */
object BackgroundManager {

    @JvmStatic
    fun setBackgroundImage(
        context: Context,
        backgroundType: BackgroundType,
        backgroundView: ImageView,
        callback: Any? = null
    ) {
        // no-op: editor uses the theme window background
    }
}
