package com.gamut.core.designsystem

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * The building blocks every bottom sheet in the app is made from.
 *
 * The idea is that a sheet is never one long list of identical rows. Each sheet picks the shapes that fit what it
 * does: a hero for "this is about that song", pills for things that happen right now, tiles for settings that are on
 * or off, a soft card for a group of related rows, chips for a short set of choices, a primary button for the one
 * thing the sheet is for. Everything is drawn from the theme ink and the cover palette, so it stays readable on
 * every cover colour, and everything is generously round to match [GamutSheetShape].
 */

/** The destructive tint (remove, delete). Readable on both light and dark sheets. */
val SheetDanger = Color(0xFFFF6B6B)

val SheetCardShape = RoundedCornerShape(28.dp)
val SheetTileShape = RoundedCornerShape(32.dp)
val SheetArtShape = RoundedCornerShape(20.dp)
private val SheetFieldShape = RoundedCornerShape(24.dp)
private val SheetPillShape = RoundedCornerShape(50)

/** The padding a sheet's content sits in: inset from the edges, clear of the navigation bar. */
fun Modifier.sheetContent(): Modifier =
    this
        .fillMaxWidth()
        .navigationBarsPadding()
        .padding(start = 16.dp, end = 16.dp, bottom = 20.dp)

/** A square cover with the sheet's rounded corners; [fallback] shows when there is no art. */
@Composable
fun SheetCover(
    url: String?,
    modifier: Modifier = Modifier,
    size: Dp = 64.dp,
    shape: Shape = SheetArtShape,
    fallbackIcon: ImageVector = TablerIcons.MusicNote,
) {
    Box(
        modifier.size(size).clip(shape).background(ink(0.08f)).thumbnailBorder(shape),
        contentAlignment = Alignment.Center,
    ) {
        if (url.isNullOrBlank()) {
            Icon(fallbackIcon, contentDescription = null, tint = ink(0.5f), modifier = Modifier.size(size * 0.42f))
        } else {
            ArtImage(url = url, modifier = Modifier.size(size), fallback = {})
        }
    }
}

/**
 * The top of a sheet: a big title with an optional subtitle, an optional [leading] (a cover) and [trailing]
 * (a small action). With [card] set it sits on its own rounded card, which is how a sheet says "this is about
 * that thing".
 */
@Composable
fun SheetHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    eyebrow: String? = null,
    card: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val frame =
        if (card) {
            Modifier.fillMaxWidth().clip(SheetTileShape).background(ink(0.07f)).padding(14.dp)
        } else {
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)
        }
    Row(modifier.then(frame), verticalAlignment = Alignment.CenterVertically) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            if (eyebrow != null) {
                Text(
                    eyebrow.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    letterSpacing = 1.sp,
                    color = ink(0.5f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = ink(),
                maxLines = if (card) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = ink(0.6f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(10.dp))
            trailing()
        }
    }
}

/** A small caps label over a group of rows. */
@Composable
fun SheetSectionLabel(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.sp,
        color = ink(0.5f),
        modifier = modifier.padding(start = 12.dp, top = 6.dp),
    )
}

/** A soft rounded card that holds a group of related rows. */
@Composable
fun SheetCard(
    modifier: Modifier = Modifier,
    fill: Color = ink(0.06f),
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth().clip(SheetCardShape).background(fill), content = content)
}

/** A hairline between two rows of a [SheetCard]; it starts under the label so it never cuts through an icon badge. */
@Composable
fun SheetCardDivider(startInset: Dp = 68.dp) {
    Box(Modifier.fillMaxWidth().padding(start = startInset).height(1.dp).background(ink(0.08f)))
}

/** Where a [SheetFold]'s title starts (16 dp padding, 28 dp icon, 12 dp gap). Content that wants to hang under the title indents by this. */
val SheetFoldInset = 56.dp

/**
 * A row of a [SheetCard] that opens and closes: an [icon], a [title], a one-line [summary] of what is inside (so a
 * closed row still says something), and a chevron that turns as it opens. [content] slides in under the row while
 * [expanded] and gets the card's full width, so it chooses its own inset ([SheetFoldInset] lines it up with the title).
 *
 * The open state is hoisted on purpose, so a sheet can offer "expand all" and keep what is open across a rebuild.
 * [badge] sits just before the chevron, for a small mark that has to stay visible while the row is closed (a warning).
 */
@Composable
fun SheetFold(
    title: String,
    icon: ImageVector,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    iconTint: Color = ink(0.75f),
    badge: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val turn by animateFloatAsState(
        if (expanded) 180f else 0f,
        tween(GamutMotion.EXPAND_MS, easing = GamutMotion.Standard),
        label = "sheet-fold-chevron",
    )
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
                .bounceClickable(role = Role.Button, onClick = onToggle)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SheetBadge(icon, tint = iconTint, size = 28.dp)
            Spacer(Modifier.width(12.dp))
            Text(title, style = MaterialTheme.typography.bodyLarge, color = ink(), maxLines = 1)
            if (summary != null) {
                Text(
                    summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = ink(0.5f),
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 12.dp),
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            if (badge != null) {
                Spacer(Modifier.width(8.dp))
                badge()
            }
            Spacer(Modifier.width(8.dp))
            Icon(TablerIcons.ChevronDown, contentDescription = null, tint = ink(0.45f), modifier = Modifier.size(20.dp).rotate(turn))
        }
        AnimatedVisibility(visible = expanded, enter = GamutMotion.expandIn, exit = GamutMotion.collapseOut) {
            Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), content = content)
        }
    }
}

/**
 * The leading mark of a row, tile or message: the bare icon, no circle behind it. [size] is the box it is centred in,
 * so labels still line up. [fill] is kept so existing callers compile, but nothing is drawn behind the icon.
 */
@Composable
fun SheetBadge(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    tint: Color = ink(),
    size: Dp = 38.dp,
    @Suppress("UNUSED_PARAMETER") fill: Color = Color.Unspecified,
) {
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(size * 0.62f))
    }
}

/**
 * One row of a [SheetCard]: a round icon badge, a label with an optional subtitle, and an optional [trailing] slot.
 * [danger] tints it for removal / deletion.
 */
@Composable
fun SheetActionRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    danger: Boolean = false,
    enabled: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
) {
    val tint = if (danger) SheetDanger else ink()
    Row(
        modifier
            .fillMaxWidth()
            .bounceClickable(enabled = enabled, focusShape = RoundedCornerShape(22.dp), onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SheetBadge(icon, tint = tint, fill = if (danger) SheetDanger.copy(alpha = 0.14f) else ink(0.1f))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) tint else tint.copy(alpha = 0.45f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = ink(0.55f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(10.dp))
            trailing()
        }
    }
}

/**
 * A big rounded tile for a setting or a quick action. It visibly fills while [selected]. [value] is an optional slot
 * under the label (an ON / OFF badge, a short status).
 */
@Composable
fun SheetTile(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    danger: Boolean = false,
    value: (@Composable () -> Unit)? = null,
) {
    val fill by animateColorAsState(
        when {
            danger -> SheetDanger.copy(alpha = 0.14f)
            selected -> ink(0.18f)
            else -> ink(0.06f)
        },
        tween(GamutMotion.CONTENT_MS),
        label = "sheet-tile-fill",
    )
    val tint = if (danger) SheetDanger else ink()
    Column(
        modifier
            .clip(SheetTileShape)
            .background(fill)
            .bounceClickable(focusShape = SheetTileShape, onClick = onClick)
            .padding(18.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        SheetBadge(
            icon,
            tint = tint,
            size = 44.dp,
            fill = if (danger) SheetDanger.copy(alpha = 0.16f) else ink(if (selected) 0.16f else 0.1f),
        )
        Spacer(Modifier.height(18.dp))
        Text(
            label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = tint,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (value != null) {
            Spacer(Modifier.height(8.dp))
            value()
        }
    }
}

/** A full-pill action: icon, label and (when there is one) its status underneath. */
@Composable
fun SheetPill(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    status: String? = null,
    enabled: Boolean = true,
) {
    Row(
        modifier
            .clip(SheetPillShape)
            .background(ink(if (enabled) 0.12f else 0.06f))
            .bounceClickable(enabled = enabled, focusShape = SheetPillShape, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = ink(if (enabled) 1f else 0.4f), modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(10.dp))
        // fill = false: a pill wraps its label unless the caller gives it a width or a weight.
        Column(Modifier.weight(1f, fill = false)) {
            Text(
                label,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = ink(if (enabled) 1f else 0.4f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (status != null) {
                Text(status, style = MaterialTheme.typography.bodySmall, color = ink(0.6f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** The one thing a sheet is for: a tall filled pill, drawn in the theme's own colours so it reads on any cover. */
@Composable
fun SheetPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    /** Swaps the label for a spinner and ignores taps: for a save or apply that is still running. */
    loading: Boolean = false,
) {
    val onFill = LocalCoverPalette.current.base
    Row(
        modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(SheetPillShape)
            .background(ink(if (enabled || loading) 1f else 0.3f))
            .bounceClickable(enabled = enabled && !loading, focusShape = SheetPillShape, onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading) {
            CircularProgressIndicator(color = onFill, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
        } else {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = onFill, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
            }
            Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = onFill)
        }
    }
}

/** One choice out of a short set (a timer length, a mode). The chosen one is filled solid. */
@Composable
fun SheetChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    caption: String? = null,
) {
    val onFill = LocalCoverPalette.current.base
    val fill by animateColorAsState(if (selected) controlOn() else ink(0.07f), tween(GamutMotion.CONTENT_MS), label = "sheet-chip-fill")
    Column(
        modifier
            .clip(RoundedCornerShape(26.dp))
            .background(fill)
            .bounceClickable(focusShape = RoundedCornerShape(26.dp), onClick = onClick)
            .padding(vertical = 18.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = if (selected) onFill else ink(),
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
        if (caption != null) {
            Text(
                caption,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) onFill.copy(alpha = 0.7f) else ink(0.55f),
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
    }
}

/** A rounded single-line text field in the sheet's ink. */
@Composable
fun SheetField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    imeAction: ImeAction = ImeAction.Done,
    onDone: () -> Unit = {},
    focusRequester: FocusRequester? = null,
) {
    Box(
        modifier
            .heightIn(min = 52.dp)
            .clip(SheetFieldShape)
            .background(ink(0.09f))
            .padding(horizontal = 18.dp, vertical = 14.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.isEmpty()) {
            Text(placeholder, color = ink(0.4f), style = MaterialTheme.typography.bodyLarge)
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.merge(TextStyle(color = ink())),
            cursorBrush = SolidColor(ink()),
            keyboardOptions = KeyboardOptions(imeAction = imeAction),
            keyboardActions = KeyboardActions(onDone = { onDone() }, onGo = { onDone() }),
            modifier = Modifier.fillMaxWidth().then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
        )
    }
}

/** A centred message for a sheet with nothing to show. */
@Composable
fun SheetEmpty(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SheetBadge(icon, size = 56.dp, tint = ink(0.7f))
        Spacer(Modifier.height(6.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = ink(), textAlign = TextAlign.Center)
        if (body != null) {
            Text(body, style = MaterialTheme.typography.bodyMedium, color = ink(0.6f), textAlign = TextAlign.Center)
        }
    }
}

/**
 * The ON / OFF value of a toggle tile or row. Deliberately neutral (theme ink only, no accent colour, no dot) so it
 * stays readable on every cover palette: ON is bold text on a soft filled pill, OFF is dim text on a quiet outline.
 */
@Composable
fun SheetToggleValue(
    on: Boolean,
    modifier: Modifier = Modifier,
) {
    val tween = tween<Color>(GamutMotion.CONTENT_MS)
    val tone by animateColorAsState(if (on) ink() else ink(0.45f), tween, label = "toggle-value-tone")
    val fill by animateColorAsState(if (on) ink(0.12f) else Color.Transparent, tween, label = "toggle-value-fill")
    val ring by animateColorAsState(if (on) ink(0.4f) else ink(0.16f), tween, label = "toggle-value-ring")
    Text(
        if (on) "ON" else "OFF",
        color = tone,
        fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
        fontSize = 12.sp,
        letterSpacing = 0.8.sp,
        modifier =
            modifier
                .clip(SheetPillShape)
                .background(fill)
                .border(1.dp, ring, SheetPillShape)
                .padding(horizontal = 12.dp, vertical = 5.dp),
    )
}
