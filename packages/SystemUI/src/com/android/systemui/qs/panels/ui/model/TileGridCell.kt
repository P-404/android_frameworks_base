/*
 * Copyright (C) 2024 The Android Open Source Project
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

package com.android.systemui.qs.panels.ui.model

import com.android.systemui.qs.fresh.freshPlace
import com.android.systemui.qs.fresh.freshTileRows
import com.android.systemui.qs.fresh.hasTallTiles
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.runtime.Immutable
import com.android.systemui.qs.panels.shared.model.SizedTile
import com.android.systemui.qs.panels.shared.model.splitInRowsSequence
import com.android.systemui.qs.panels.ui.viewmodel.EditTileViewModel
import com.android.systemui.qs.shared.model.CategoryAndName

/** Represents an item from a grid associated with a row and a span */
sealed interface GridCell {
    val row: Int
    val span: GridItemSpan
}

/**
 * Represents a [EditTileViewModel] from a grid associated with a tile format and the row and column
 * it's positioned at
 */
@Immutable
data class TileGridCell(
    override val tile: EditTileViewModel,
    override val row: Int,
    override val width: Int,
    override val span: GridItemSpan = GridItemSpan(width),
    val column: Int,
) : GridCell, SizedTile<EditTileViewModel>, CategoryAndName by tile {
    val key: String = "${tile.tileSpec.spec}-$row"

    constructor(
        sizedTile: SizedTile<EditTileViewModel>,
        row: Int,
        column: Int,
    ) : this(tile = sizedTile.tile, row = row, column = column, width = sizedTile.width)
}

/** P404: a cell under a tall tile's first row, which the tile draws over; shows nothing. */
@Immutable
data class TallTilePartGridCell(override val row: Int, override val span: GridItemSpan) : GridCell

/** Represents an empty space used to fill incomplete rows. Will always display as a 1x1 tile */
@Immutable
data class SpacerGridCell(
    override val row: Int,
    override val span: GridItemSpan = GridItemSpan(1),
) : GridCell

/**
 * Generates a list of [GridCell] from a list of [SizedTile]
 *
 * Builds rows based on the tiles' widths, and fill each hole with a [SpacerGridCell]
 *
 * @param startingRow The row index the grid is built from, used in cases where only end rows need
 *   to be regenerated
 */
fun List<SizedTile<EditTileViewModel>>.toGridCells(
    columns: Int,
    startingRow: Int = 0,
): List<GridCell> {
    if (hasTallTiles(map { it.tile.tileSpec })) return toTallGridCells(columns, startingRow)
    return splitInRowsSequence(this, columns)
        .flatMapIndexed { rowIndex, sizedTiles ->
            val correctedRowIndex = rowIndex + startingRow
            var column = 0
            val row: List<GridCell> =
                sizedTiles.map {
                    TileGridCell(it, correctedRowIndex, column).also { cell ->
                        column += cell.width
                    }
                }

            // Fill the incomplete rows with spacers
            val numSpacers = columns - sizedTiles.sumOf { it.width }
            row.toMutableList().apply {
                repeat(numSpacers) { add(SpacerGridCell(correctedRowIndex)) }
            }
        }
        .toList()
}

/** P404: the grid with tall tiles, placed as QS places them (freshPlace). */
private fun List<SizedTile<EditTileViewModel>>.toTallGridCells(
    columns: Int,
    startingRow: Int,
): List<GridCell> {
    val widths = map { it.width.coerceIn(1, columns) }
    val placement = freshPlace(widths, map { freshTileRows(it.tile.tileSpec) }, columns)
    val cover = Array(placement.rowCount) { IntArray(columns) { -1 } }
    for (i in indices) {
        val height = freshTileRows(this[i].tile.tileSpec)
        for (y in placement.rows[i] until placement.rows[i] + height) {
            for (x in placement.columns[i] until placement.columns[i] + widths[i]) cover[y][x] = i
        }
    }
    val cells = ArrayList<GridCell>()
    for (y in 0 until placement.rowCount) {
        var x = 0
        while (x < columns) {
            val i = cover[y][x]
            if (i < 0) {
                cells.add(SpacerGridCell(y + startingRow))
                x++
            } else {
                if (placement.rows[i] == y) {
                    cells.add(TileGridCell(this[i], y + startingRow, x))
                } else {
                    cells.add(TallTilePartGridCell(y + startingRow, GridItemSpan(widths[i])))
                }
                x += widths[i]
            }
        }
    }
    return cells
}
