package dev.itedit.feature.editor

import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.Gravity
import android.view.SurfaceView
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.Player

/** The first presentation display (HDMI/USB-C monitor, Miracast), or null; follows plug and unplug (P2-21b). */
@Composable
internal fun rememberExternalDisplay(): Display? {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(DisplayManager::class.java) }
    var display by remember { mutableStateOf(manager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).firstOrNull()) }
    DisposableEffect(manager) {
        val listener = object : DisplayManager.DisplayListener {
            private fun refresh() {
                display = manager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).firstOrNull()
            }
            override fun onDisplayAdded(displayId: Int) = refresh()
            override fun onDisplayRemoved(displayId: Int) = refresh()
            override fun onDisplayChanged(displayId: Int) = refresh()
        }
        manager.registerDisplayListener(listener, null)
        onDispose { manager.unregisterDisplayListener(listener) }
    }
    return display
}

/**
 * Full-screen preview on [display] (external monitor, P2-21b): the player renders there instead of the phone
 * while this is in composition, letterboxed to [aspect] (width / height). Taking it out of composition gives the
 * picture back to the phone.
 */
@Composable
internal fun ExternalPreview(display: Display, player: Player, aspect: Float, onFailed: () -> Unit) {
    val context = LocalContext.current
    val latestAspect by rememberUpdatedState(aspect)
    var frameRef by remember { mutableStateOf<AspectFrame?>(null) }
    // Frame shape changes re-lay out the same window instead of reopening it.
    SideEffect { frameRef?.aspect = aspect }
    DisposableEffect(display, player) {
        val presentation = Presentation(context, display)
        val surface = SurfaceView(presentation.context)
        val frame = AspectFrame(presentation.context, latestAspect).apply {
            setBackgroundColor(Color.BLACK)
            addView(surface, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER))
        }
        presentation.setContentView(frame)
        // The display can vanish between detection and show(); then the phone keeps the picture.
        val shown = runCatching { presentation.show() }.isSuccess
        if (shown) {
            frameRef = frame
            player.setVideoSurfaceView(surface)
        } else {
            onFailed()
        }
        onDispose {
            frameRef = null
            if (shown) {
                player.clearVideoSurfaceView(surface)
                presentation.dismiss()
            }
        }
    }
}

/** Centers its child at the largest size with the given aspect ratio. */
private class AspectFrame(context: Context, aspect: Float) : FrameLayout(context) {
    var aspect: Float = aspect
        set(value) {
            if (field != value) {
                field = value
                requestLayout()
            }
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        val safeAspect = if (aspect.isFinite() && aspect > 0f) aspect else 16f / 9f
        val (cw, ch) = if (w / safeAspect <= h) w to (w / safeAspect).toInt() else (h * safeAspect).toInt() to h
        for (i in 0 until childCount) {
            getChildAt(i).measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY))
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            val x = (right - left - c.measuredWidth) / 2
            val y = (bottom - top - c.measuredHeight) / 2
            c.layout(x, y, x + c.measuredWidth, y + c.measuredHeight)
        }
    }
}
