package com.gamut.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import kotlinx.coroutines.delay

/**
 * Puts the first focus on this element when the page appears on a TV, so a remote user lands on the main action
 * (Play, the search field, the first row) instead of staring at a screen where nothing is highlighted yet. It does
 * nothing on a touch device, where no focus ring should appear until a keyboard is used.
 *
 * Give [enabled] = false to hold back (a page still sliding in, a sheet that is covering this one).
 */
@Composable
fun Modifier.autoFocusOnTv(enabled: Boolean = true): Modifier {
    val requester = remember { FocusRequester() }
    val tv = isTv()
    LaunchedEffect(tv, enabled) {
        if (tv && enabled) runCatching { requester.requestFocus() }
    }
    return this.focusRequester(requester)
}

/**
 * Like [autoFocusOnTv] but with a caller-owned [requester], for when something else (a back-navigation, a sheet
 * closing) needs to put the focus back on this element later.
 */
@Composable
fun Modifier.autoFocusOnTv(
    requester: FocusRequester,
    enabled: Boolean = true,
): Modifier {
    val tv = isTv()
    LaunchedEffect(tv, enabled) {
        if (tv && enabled) runCatching { requester.requestFocus() }
    }
    return this.focusRequester(requester)
}

/**
 * Moves focus into a freshly opened window (a sheet, a dialog) on a TV. A window of its own starts with nothing
 * focused, which leaves a remote with no visible starting point; this hands the focus to the first focusable
 * element inside. Call it once from the window's content. It does nothing on a touch device.
 */
@Composable
fun EnterFocusOnTv() {
    val manager = LocalFocusManager.current
    val tv = isTv()
    LaunchedEffect(tv) {
        if (!tv) return@LaunchedEffect
        // The window has to be laid out before there is anything to focus, so wait a frame and retry a few times.
        repeat(5) {
            withFrameNanos { }
            if (manager.moveFocus(FocusDirection.Next)) return@LaunchedEffect
            delay(100)
        }
    }
}

/**
 * The remote's Menu key (the "context menu" button, also long-press on some remotes and the keyboard's menu key)
 * opens the same actions a touch user gets from a long press or a "more" button. Fires on key down and consumes it.
 */
fun Modifier.onMenuKey(action: () -> Unit): Modifier =
    this.onKeyEvent { event ->
        if (event.type == KeyEventType.KeyDown && event.key == Key.Menu) {
            action()
            true
        } else {
            false
        }
    }
