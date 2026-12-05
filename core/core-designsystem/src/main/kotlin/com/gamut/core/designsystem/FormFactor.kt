package com.gamut.core.designsystem

import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * What kind of screen the app is drawn on. It decides how big the touch / focus targets are, how much room is kept
 * around the edges, and whether the app has to work with a D-pad remote.
 *
 *  - [Phone]: a handheld, held in portrait or landscape.
 *  - [Tablet]: a touch screen with a short side of at least 600dp.
 *  - [Tv]: a television (or anything that reports the leanback feature). Driven by a remote, seen from a distance.
 */
enum class FormFactor { Phone, Tablet, Tv }

/** The form factor of this window. [GamutTheme] provides the real value; a bare composition falls back to [FormFactor.Phone]. */
val LocalFormFactor = compositionLocalOf { FormFactor.Phone }

@Composable
fun rememberFormFactor(): FormFactor {
    val context = LocalContext.current
    val config = LocalConfiguration.current
    return remember(config.uiMode, config.smallestScreenWidthDp) {
        val television = config.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION
        when {
            television -> FormFactor.Tv
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) -> FormFactor.Tv
            config.smallestScreenWidthDp >= 600 -> FormFactor.Tablet
            else -> FormFactor.Phone
        }
    }
}

/** True on a television: everything has to be reachable and visible with a D-pad. */
@Composable
fun isTv(): Boolean = LocalFormFactor.current == FormFactor.Tv

/** True on anything bigger than a phone held upright. Tablets, TVs. */
@Composable
fun isLargeScreen(): Boolean = LocalFormFactor.current != FormFactor.Phone

/**
 * The room a wide page keeps clear on its left and right. Phones keep the usual 24dp, tablets a bit more, and a TV
 * keeps the 5% "action safe" margin so nothing sits on the edge of an overscanned panel.
 */
@Composable
fun wideEdgeMargin(): Dp =
    when (LocalFormFactor.current) {
        FormFactor.Phone -> 24.dp
        FormFactor.Tablet -> 32.dp
        FormFactor.Tv -> 48.dp
    }

/** Top and bottom room a TV keeps clear (the 5% action-safe margin); zero elsewhere. */
@Composable
fun tvVerticalMargin(): Dp = if (LocalFormFactor.current == FormFactor.Tv) 24.dp else 0.dp

/**
 * How many columns a list of rows should use at [width]. A phone and a narrow window keep one column; a wide window
 * splits long lists into two or three so a song row is never stretched across the whole screen, yet every row stays in
 * one scroll axis (which is what keeps D-pad navigation predictable).
 */
fun listColumnsFor(width: Dp): Int =
    when {
        width >= 1500.dp -> 3
        width >= 900.dp -> 2
        else -> 1
    }

/** [listColumnsFor] for the current window. */
@Composable
fun rememberListColumns(): Int = listColumnsFor(LocalConfiguration.current.screenWidthDp.dp)

/**
 * The extra side gutter a wide page adds on top of its own 24dp padding: a little on a tablet, enough on a TV to
 * reach the 5% action-safe margin.
 */
@Composable
fun wideGutter(): Dp = if (LocalFormFactor.current == FormFactor.Tv) 28.dp else 16.dp
