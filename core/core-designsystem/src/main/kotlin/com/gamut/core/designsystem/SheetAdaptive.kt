package com.gamut.core.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * Layout helpers that let a sheet use the width it is given.
 *
 * A sheet on a tablet or TV is as wide as the screen. Instead of stacking everything in one long column (or squeezing
 * it into a strip in the middle), the sheets split their content into two panes with [SheetColumns] and spread their
 * tiles out with [SheetTileGrid]. On a phone held upright the very same code collapses back into one column, so a
 * sheet is written once.
 *
 * Both keep every control in a single vertical scroll, which is what makes D-pad navigation predictable: down moves
 * down, left / right moves between the panes.
 */

/**
 * Two panes side by side on a wide window, one after the other on a narrow one. Put what the sheet is *about* (its
 * header, the quick actions) in [start] and the longer, secondary content (lists, settings) in [end].
 */
@Composable
fun SheetColumns(
    modifier: Modifier = Modifier,
    spacing: Dp = 12.dp,
    startWeight: Float = 1f,
    endWeight: Float = 1f,
    start: @Composable ColumnScope.() -> Unit,
    end: @Composable ColumnScope.() -> Unit,
) {
    if (isWideLayout()) {
        Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing * 2)) {
            Column(Modifier.weight(startWeight), verticalArrangement = Arrangement.spacedBy(spacing), content = start)
            Column(Modifier.weight(endWeight), verticalArrangement = Arrangement.spacedBy(spacing), content = end)
        }
    } else {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing)) {
            start()
            end()
        }
    }
}

/** How many tiles fit across a sheet: two on a phone, more as the window widens. */
@Composable
fun rememberSheetTileColumns(): Int =
    when (rememberListColumns()) {
        3 -> 4
        2 -> 3
        else -> 2
    }

/**
 * [items] laid out in rows of [columns] tiles of equal width and equal height (the tallest tile in a row sets it).
 * An unfinished last row leaves its spare cells empty so every tile keeps the same width.
 */
@Composable
fun <T> SheetTileGrid(
    items: List<T>,
    modifier: Modifier = Modifier,
    columns: Int = rememberSheetTileColumns(),
    spacing: Dp = 12.dp,
    tile: @Composable (item: T, modifier: Modifier) -> Unit,
) {
    val perRow = columns.coerceAtLeast(1)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing)) {
        items.chunked(perRow).forEach { rowItems ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(spacing)) {
                rowItems.forEach { item -> tile(item, Modifier.weight(1f).fillMaxHeight()) }
                repeat(perRow - rowItems.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
