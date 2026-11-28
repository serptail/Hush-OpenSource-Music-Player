package com.gamut.feature.playerui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.ViewTreeObserver
import android.view.WindowManager
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * The status bar's insets as if it were showing. The player hides the bar, and plain `statusBars`
 * drops to zero then, which would slide the whole layout up under the cutout. This keeps the layout
 * where it was. The one opt-in for the experimental API lives here so no caller needs one.
 */
internal val WindowInsets.Companion.playerStatusBars: WindowInsets
    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    get() = WindowInsets.statusBarsIgnoringVisibility

/**
 * Removes the status bar (clock, notification icons, battery) while [hidden], the way Sekai's
 * expanded player does: FLAG_FULLSCREEN plus an insets-controller hide, the cutout allowed to
 * extend over the short edges, and the hide re-applied whenever the window regains focus so a
 * dialog or the notification shade can't leave it showing. A swipe from the top edge still brings
 * it back for a moment. Only the status bar is touched; the navigation bar stays as it is.
 */
@Composable
internal fun HideStatusBar(hidden: Boolean) {
    val view = LocalView.current
    DisposableEffect(hidden, view) {
        val activity = view.context.findActivity()
        if (!hidden || activity == null) return@DisposableEffect onDispose {}

        val window = activity.window
        val controller = WindowCompat.getInsetsController(window, view)
        val previousCutout =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) window.attributes.layoutInDisplayCutoutMode else 0

        fun hide() {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.statusBars())
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes =
                window.attributes.apply {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        hide()

        val onFocus = ViewTreeObserver.OnWindowFocusChangeListener { focused -> if (focused) hide() }
        view.viewTreeObserver.addOnWindowFocusChangeListener(onFocus)

        onDispose {
            if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnWindowFocusChangeListener(onFocus)
            window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
            controller.show(WindowInsetsCompat.Type.statusBars())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = previousCutout }
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
