/*
 * Copyright (C) 2026 Project 404
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.systemui.qs.fresh

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import com.android.systemui.qs.pipeline.shared.TileSpec
import com.android.systemui.qs.tiles.SmartTile
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * The grid for tiles taller than a row: the smart tile is a 2x2 square, the design's device tile.
 * Tiles keep their order; each takes the first free place at or after the end of the one before,
 * so small tiles fill the rows beside a square. Without tall tiles this places exactly like the
 * stock spanned grid (a tile too wide for the rest of its row starts the next one), and the stock
 * grid is still used then.
 */

/** Columns [spec] takes: the smart tile is two wide. */
fun freshTileWidth(spec: TileSpec, width: Int, columns: Int): Int =
    if (spec == SmartTile.SPEC) min(2, columns) else width

/** Rows [spec] takes. */
fun freshTileRows(spec: TileSpec): Int = if (spec == SmartTile.SPEC) 2 else 1

fun hasTallTiles(specs: List<TileSpec>): Boolean = specs.any { freshTileRows(it) > 1 }

/** Where each of the first [count] tiles sits, and the rows they take. */
class FreshPlacement(val count: Int, val rows: IntArray, val columns: IntArray, val rowCount: Int)

/**
 * Places tiles of [widths] x [heights] in [columns], stopping before the first that would not fit
 * in [maxRows]. A tile taller than [maxRows] is still placed when it is the first, so a page
 * always progresses.
 */
fun freshPlace(
    widths: List<Int>,
    heights: List<Int>,
    columns: Int,
    maxRows: Int = Int.MAX_VALUE,
): FreshPlacement {
    val n = widths.size
    val rows = IntArray(n)
    val cols = IntArray(n)
    val taken = ArrayList<BooleanArray>()
    fun free(r: Int, c: Int, w: Int, h: Int): Boolean {
        for (y in r until r + h) {
            val line = taken.getOrNull(y) ?: continue
            for (x in c until c + w) if (line[x]) return false
        }
        return true
    }
    var row = 0
    var col = 0
    var rowCount = 0
    var count = 0
    for (i in 0 until n) {
        val w = widths[i].coerceIn(1, columns)
        val h = max(1, heights[i])
        var r = row
        var c = col
        while (true) {
            if (c + w > columns) {
                r++
                c = 0
                continue
            }
            if (r + h > maxRows && !(i == 0 && r == 0)) break
            if (free(r, c, w, h)) break
            c++
        }
        if (r + h > maxRows && !(i == 0 && r == 0)) break
        while (taken.size < r + h) taken.add(BooleanArray(columns))
        for (y in r until r + h) for (x in c until c + w) taken[y][x] = true
        rows[i] = r
        cols[i] = c
        rowCount = max(rowCount, r + h)
        row = r
        col = c + w
        count++
    }
    return FreshPlacement(count, rows, cols, rowCount)
}

/** Splits tiles of [widths] x [heights] into pages of [rows] rows, as index ranges. */
fun freshPages(widths: List<Int>, heights: List<Int>, columns: Int, rows: Int): List<IntRange> {
    val pages = ArrayList<IntRange>()
    var start = 0
    while (start < widths.size) {
        val count =
            freshPlace(
                    widths.subList(start, widths.size),
                    heights.subList(start, heights.size),
                    columns,
                    rows,
                )
                .count
        pages.add(start until start + count)
        start += count
    }
    return pages
}

/**
 * Lays out [placement] in [columns], like VerticalSpannedGrid: a row is as tall as its tallest
 * one-row tile (one [cell] if it has none), a tall tile spans its rows and the gaps between them.
 */
@Composable
fun FreshTileGrid(
    placement: FreshPlacement,
    widths: List<Int>,
    heights: List<Int>,
    columns: Int,
    columnSpacing: Dp,
    rowSpacing: Dp,
    cell: Dp,
    modifier: Modifier = Modifier,
    keys: (index: Int) -> Any = { it },
    content:
        @Composable
        BoxScope.(index: Int, column: Int, isFirstInRow: Boolean, isLastInRow: Boolean) -> Unit,
) {
    val count = placement.count
    Layout(
        {
            for (i in 0 until count) {
                key(keys(i)) {
                    Box(Modifier.semantics { collectionItemInfo = CollectionItemInfo(i, 1, 0, 1) }) {
                        val column = placement.columns[i]
                        content(
                            i,
                            column,
                            column == 0,
                            column + widths[i].coerceIn(1, columns) >= columns ||
                                placement.rows.getOrNull(i + 1)?.let { it != placement.rows[i] }
                                    ?: true,
                        )
                    }
                }
            }
        },
        modifier.semantics { collectionInfo = CollectionInfo(count, 1) },
    ) { measurables, constraints ->
        check(constraints.hasBoundedWidth) { "Width must be constrained" }
        val width = constraints.maxWidth
        val gapX = columnSpacing.toPx()
        val gapY = rowSpacing.roundToPx()
        val step = (width - gapX * (columns - 1)) / columns + gapX
        fun left(c: Int) = (c * step).roundToInt()
        fun right(c: Int) = (c * step - gapX).roundToInt()
        // A row is as tall as its one-row tiles (squished ones too); a row holding only parts of
        // tall tiles is one cell.
        val rowHeights = IntArray(placement.rowCount) { -1 }
        // As VerticalSpannedGrid: in a bounded height, each row gets its share of it.
        val rowMax =
            if (!constraints.hasBoundedHeight || placement.rowCount == 0) Constraints.Infinity
            else
                max(
                    0,
                    (constraints.maxHeight - (placement.rowCount - 1) * gapY) /
                        placement.rowCount,
                )
        val placeables = arrayOfNulls<Placeable>(count)
        // One-row tiles first: they set their rows' heights.
        for (i in 0 until count) {
            if (heights[i] > 1) continue
            val c = placement.columns[i]
            val w = right(c + widths[i].coerceIn(1, columns)) - left(c)
            val p = measurables[i].measure(Constraints(w, w, 0, rowMax))
            placeables[i] = p
            rowHeights[placement.rows[i]] = max(rowHeights[placement.rows[i]], p.height)
        }
        val cellPx = cell.roundToPx()
        for (r in rowHeights.indices) if (rowHeights[r] < 0) rowHeights[r] = min(cellPx, rowMax)
        val tops = IntArray(placement.rowCount)
        for (r in 1 until placement.rowCount) tops[r] = tops[r - 1] + rowHeights[r - 1] + gapY
        for (i in 0 until count) {
            if (heights[i] <= 1) continue
            val c = placement.columns[i]
            val w = right(c + widths[i].coerceIn(1, columns)) - left(c)
            val r = placement.rows[i]
            val last = min(r + heights[i], placement.rowCount) - 1
            val h = tops[last] + rowHeights[last] - tops[r]
            placeables[i] = measurables[i].measure(Constraints.fixed(w, h))
        }
        val height =
            if (placement.rowCount == 0) 0
            else tops[placement.rowCount - 1] + rowHeights[placement.rowCount - 1]
        layout(width, height) {
            for (i in 0 until count) {
                placeables[i]!!.placeRelative(left(placement.columns[i]), tops[placement.rows[i]])
            }
        }
    }
}
