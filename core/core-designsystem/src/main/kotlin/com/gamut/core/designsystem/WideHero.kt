package com.gamut.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow

/*
 * The header of an album, playlist, artist or folder page on a wide window.
 *
 * It replaces the old two-pane split (a hero column pinned on the left, the songs in a narrow column on the right).
 * The hero is now a full-width banner at the top of the *same* scroll as the songs: cover on the left, everything
 * about it on the right, then the list underneath using the whole width. One scroll axis means a remote's Down key
 * always goes forward through the page instead of getting stuck in whichever pane happens to have focus.
 */

/** The cover size of a wide hero: tied to the window height so it is never taller than about a third of the screen. */
@Composable
fun wideHeroArtSize(): Dp {
    val height = LocalConfiguration.current.screenHeightDp.dp
    val max = if (isTv()) 300.dp else 260.dp
    return (height * 0.38f).coerceIn(150.dp, max)
}

/**
 * [art] draws the cover at the size it is given; [content] is the column of title, details and actions beside it.
 * With [clearsTopBar] it leaves room above for the back button a page pins in its top corner; a page that already
 * lays its own top bar out above the list passes false.
 */
@Composable
fun WideHero(
    modifier: Modifier = Modifier,
    horizontalMargin: Dp = wideEdgeMargin(),
    clearsTopBar: Boolean = true,
    art: @Composable (size: Dp) -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val edge = horizontalMargin
    val artSize = wideHeroArtSize()
    Row(
        modifier
            .fillMaxWidth()
            .then(if (clearsTopBar) Modifier.statusBarsPadding() else Modifier)
            .padding(
                start = edge,
                end = edge,
                top = if (clearsTopBar) 64.dp + tvVerticalMargin() else 8.dp,
                bottom = 20.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (isTv()) 40.dp else 32.dp),
    ) {
        art(artSize)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center, content = content)
    }
}

/** The big title of a wide hero. */
@Composable
fun WideHeroTitle(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        style =
            (if (isTv()) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.headlineMedium).copy(
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.3).sp,
            ),
        color = ink(),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/**
 * A pill action under a hero. The [primary] one is the solid, bold action of the page; the rest are quiet. With
 * [autoFocus] a TV starts with focus on it, so a remote's centre button immediately does the obvious thing.
 */
@Composable
fun HeroPillButton(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    autoFocus: Boolean = false,
) {
    val palette = LocalCoverPalette.current
    val tv = isTv()
    val foreground = if (primary) palette.base else ink()
    Row(
        modifier
            .autoFocusOnTv(enabled = autoFocus)
            .pressScale(onClick = onClick, focusCorner = 999.dp)
            .clip(RoundedCornerShape(50))
            .background(if (primary) ink(0.95f) else ink(0.13f))
            .padding(horizontal = if (tv) 34.dp else 26.dp, vertical = if (tv) 16.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = foreground, modifier = Modifier.size(if (tv) 22.dp else 16.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = foreground,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}
