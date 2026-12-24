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

package com.android.systemui.qs.panels.ui.compose

import com.android.systemui.qs.panels.ui.compose.infinitegrid.FreshSmartTile
import com.android.systemui.qs.tiles.SmartTile
import com.android.systemui.qs.fresh.freshTileRows
import com.android.systemui.qs.fresh.freshPlace
import com.android.systemui.qs.fresh.FreshTileGrid
import androidx.compose.foundation.layout.BoxScope
import com.android.systemui.qs.panels.ui.compose.infinitegrid.LocalTileHeight
import com.android.systemui.qs.fresh.spanRows
import com.android.systemui.qs.fresh.freshTileMotion
import com.android.systemui.qs.fresh.LocalShadeFractions
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.util.fastMap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.compose.animation.scene.ContentScope
import com.android.systemui.compose.modifiers.sysuiResTag
import com.android.systemui.grid.ui.compose.VerticalSpannedGrid
import com.android.systemui.qs.panels.ui.compose.infinitegrid.TileCellHeight
import com.android.systemui.qs.composefragment.ui.GridAnchor
import com.android.systemui.qs.panels.ui.compose.infinitegrid.Tile
import com.android.systemui.qs.panels.ui.viewmodel.BounceableTileViewModel
import com.android.systemui.qs.panels.ui.viewmodel.QuickQuickSettingsViewModel
import com.android.systemui.qs.shared.ui.QuickSettings.Elements.toElementKey
import com.android.systemui.res.R

@Composable
fun ContentScope.QuickQuickSettings(
    viewModel: QuickQuickSettingsViewModel,
    modifier: Modifier = Modifier,
    listening: () -> Boolean,
) {
    val columns = viewModel.columns
    val sizedTiles = viewModel.tileViewModels
    val tiles = sizedTiles.fastMap { it.tile }
    val squishiness by viewModel.squishinessViewModel.squishiness.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    Box(modifier = modifier) {
        GridAnchor()

        val bounceables =
            remember(sizedTiles) { List(sizedTiles.size) { BounceableTileViewModel() } }
        val spans by remember(sizedTiles) { derivedStateOf { sizedTiles.fastMap { it.width } } }
        val fractions = LocalShadeFractions.current
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val gap = dimensionResource(R.dimen.qs_tile_margin_horizontal)
        val heights =
            remember(sizedTiles) { sizedTiles.fastMap { freshTileRows(it.tile.spec) } }
        // P404: with the 2x2 smart tile the grid places tiles around it; otherwise it is stock.
        val placement =
            remember(spans, heights, columns) {
                if (heights.any { it > 1 }) freshPlace(spans, heights, columns) else null
            }
        val rows =
            remember(spans, columns, placement) { placement?.rows ?: spanRows(spans, columns) }
        val rowCount = placement?.rowCount ?: ((rows.lastOrNull() ?: 0) + 1)
        val cellContent:
            @Composable
            BoxScope.(Int, Int, Boolean, Boolean) -> Unit =
            { spanIndex, column, isFirstInColumn, isLastInColumn ->
                val it = sizedTiles[spanIndex]
                val motion =
                    Modifier.freshTileMotion(
                        fractions,
                        row = rows[spanIndex],
                        rowCount = rowCount,
                        column = column,
                        columns = columns,
                        cell = LocalTileHeight.current,
                        gap = gap,
                        rtl = rtl,
                        unfoldBelow = false,
                    )
                Element(it.tile.spec.toElementKey(), Modifier) {
                    if (it.tile.spec == SmartTile.SPEC) {
                        FreshSmartTile(it.tile, motion)
                    } else {
                        Tile(
                            modifier = motion,
                            tile = it.tile,
                            iconOnly = it.isIcon,
                            squishiness = { squishiness },
                            coroutineScope = scope,
                            bounceableInfo =
                                bounceables.bounceableInfo(
                                    it,
                                    index = spanIndex,
                                    column = column,
                                    columns = columns,
                                    isFirstInRow = isFirstInColumn,
                                    isLastInRow = isLastInColumn,
                                ),
                            tileHapticsViewModelFactory = viewModel.tileHapticsViewModelFactory,
                            // There should be no QuickQuickSettings when the details view is
                            // enabled.
                            detailsViewModel = null,
                            isVisible = listening,
                        )
                    }
                }
            }
        TileCellHeight(columns) {
            if (placement != null) {
                FreshTileGrid(
                    placement = placement,
                    widths = spans,
                    heights = heights,
                    columns = columns,
                    columnSpacing = dimensionResource(R.dimen.qs_tile_margin_horizontal),
                    rowSpacing = dimensionResource(R.dimen.qs_tile_margin_vertical),
                    cell = LocalTileHeight.current,
                    modifier = Modifier.sysuiResTag("qqs_tile_layout"),
                    keys = { sizedTiles[it].tile.spec },
                    content = cellContent,
                )
            } else {
                VerticalSpannedGrid(
                    columns = columns,
                    columnSpacing = dimensionResource(R.dimen.qs_tile_margin_horizontal),
                    rowSpacing = dimensionResource(R.dimen.qs_tile_margin_vertical),
                    spans = spans,
                    modifier = Modifier.sysuiResTag("qqs_tile_layout"),
                    keys = { sizedTiles[it].tile.spec },
                    composables = cellContent,
                )
            }
        }
    }

    TileListener(tiles, listening)
}
