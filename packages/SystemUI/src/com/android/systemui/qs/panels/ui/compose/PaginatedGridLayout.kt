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

import androidx.compose.foundation.layout.Arrangement.spacedBy
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.integerResource
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.android.compose.animation.scene.ContentScope
import com.android.compose.modifiers.padding
import com.android.systemui.common.ui.compose.PagerDots
import com.android.systemui.compose.modifiers.sysuiResTag
import com.android.systemui.development.ui.compose.BuildNumber
import com.android.systemui.development.ui.viewmodel.BuildNumberViewModel
import com.android.systemui.lifecycle.rememberViewModel
import com.android.systemui.qs.footer.ui.viewmodel.FooterActionsDataUsageViewModel
import com.android.systemui.qs.panels.dagger.PaginatedBaseLayoutType
import com.android.systemui.qs.panels.ui.compose.Dimensions.FooterHeight
import com.android.systemui.qs.panels.ui.compose.Dimensions.InterPageSpacing
import com.android.systemui.qs.panels.ui.viewmodel.PaginatedGridViewModel
import com.android.systemui.qs.panels.ui.viewmodel.TileViewModel
import com.android.systemui.res.R
import javax.inject.Inject
import kotlinx.coroutines.launch
import kotlin.math.abs
import com.android.systemui.qs.fresh.freshColors
import com.android.systemui.qs.fresh.freshBelowTiles
import com.android.systemui.qs.fresh.LocalShadeFractions
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.draw.drawBehind
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.clickable

class PaginatedGridLayout
@Inject
constructor(
    private val viewModelFactory: PaginatedGridViewModel.Factory,
    @PaginatedBaseLayoutType private val delegateGridLayout: PaginatableGridLayout,
    private val dataUsageViewModel: FooterActionsDataUsageViewModel,
) : GridLayout by delegateGridLayout {
    @Composable
    override fun ContentScope.TileGrid(
        tiles: List<TileViewModel>,
        modifier: Modifier,
        listening: () -> Boolean,
        enableRevealEffect: Boolean,
    ) {
        val viewModel =
            rememberViewModel(traceName = "PaginatedGridLayout-TileGrid") {
                viewModelFactory.create()
            }
        val delegateGridViewModel =
            rememberViewModel(traceName = "PaginatedGridLayout-TileGrid") {
                delegateGridLayout.viewModelFactory.create()
            }

        val rows = integerResource(R.integer.quick_settings_paginated_grid_num_rows)
        val pages =
            remember(tiles, rows, *delegateGridViewModel.pageKeys) {
                delegateGridViewModel.splitIntoPages(tiles, rows)
            }

        val pagerState = rememberPagerState(0) { pages.size }

        LaunchedEffect(listening, pagerState) {
            snapshotFlow { listening() }
                .collect {
                    // Whenever we go from not listening to listening, we should be in the first
                    // page. If we did this when going from listening to not listening, opening
                    // edit mode in second page will cause it to go to first page during the
                    // transition.
                    if (listening()) {
                        pagerState.scrollToPage(0)
                    }
                }
        }

        // Used to track if this is currently in the first page or not, for animations
        LaunchedEffect(key1 = pagerState) {
            snapshotFlow { pagerState.currentPage == 0 }.collect { viewModel.inFirstPage = it }
        }

        Column(modifier) {
            val contentPaddingValue =
                if (pages.size > 1) {
                    InterPageSpacing
                } else {
                    0.dp
                }
            val contentPadding = PaddingValues(horizontal = contentPaddingValue)
            val nestedScrollConnection =
                remember(viewModel) {
                    object : NestedScrollConnection {
                        override suspend fun onPreFling(available: Velocity): Velocity {
                            viewModel.registerSideSwipeGesture()
                            return Velocity.Zero
                        }
                    }
                }

            /* Use negative padding equal with value equal to content padding. That way, each page
             * layout extends to the sides, but the content is as if there was no padding. That
             * way, the clipping bounds of the HorizontalPager extend beyond the tiles in each page.
             */
            HorizontalPager(
                state = pagerState,
                modifier =
                    Modifier.sysuiResTag("qs_pager")
                        .padding(horizontal = { -contentPaddingValue.roundToPx() })
                        .nestedScroll(nestedScrollConnection),
                contentPadding = contentPadding,
                pageSpacing = if (pages.size > 1) InterPageSpacing else 0.dp,
                beyondViewportPageCount = (pages.size - 1).coerceAtLeast(0),
                verticalAlignment = Alignment.Top,
            ) {
                val page = pages[it]

                with(delegateGridLayout) {
                    TileGrid(
                        tiles = page,
                        modifier = Modifier,
                        listening = listening,
                        enableRevealEffect = false,
                    )
                }
            }
            FooterBar(
                buildNumberViewModelFactory = viewModel.buildNumberViewModelFactory,
                pagerState = pagerState,
                showArrowsInPager = viewModel.showArrowsInPagerDots,
                dataUsageViewModel = dataUsageViewModel,
            )
        }
    }
}

private object Dimensions {
    // P404: the dots row is 32dp, directly above brightness.
    val FooterHeight = 32.dp
    val InterPageSpacing = 16.dp
}

@Composable
private fun FooterBar(
    buildNumberViewModelFactory: BuildNumberViewModel.Factory,
    pagerState: PagerState,
    showArrowsInPager: Boolean,
    dataUsageViewModel: FooterActionsDataUsageViewModel? = null,
) {
    // Use requiredHeight so it won't be squished if the view doesn't quite fit. As this is
    // expected to be inside a scrollable container, this should not be an issue.
    // Also, we construct the layout this way to do the following:
    // * PagerDots is centered in the row, taking as much space as it needs.
    // * On the start side, we place the BuildNumber, taking as much space as it needs, but
    //   constrained by the available space left over after PagerDots.
    // * The end side is left empty so PagerDots stays centered; the edit mode button is in the
    //   footer actions, next to the settings button.
    Row(
        modifier =
            Modifier.requiredHeight(FooterHeight)
                .fillMaxWidth()
                .freshBelowTiles(LocalShadeFractions.current),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = spacedBy(8.dp),
    ) {
        Row(Modifier.weight(1f)) {
            BuildNumber(
                viewModelFactory = buildNumberViewModelFactory,
                dataUsageViewModel = dataUsageViewModel,
            )
            Spacer(modifier = Modifier.weight(1f))
        }
        if (showArrowsInPager) {
            PagerDots(
                pagerState = pagerState,
                activeColor = MaterialTheme.colorScheme.onSurfaceVariant,
                nonActiveColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .5f),
                modifier = Modifier.wrapContentWidth(),
                showArrows = true,
                clickToCyclePages = false,
            )
        } else {
            FreshPageDots(pagerState, freshColors().ink)
        }
        Spacer(Modifier.weight(1f))
    }
}

/** P404: page dots, the active 16dp pill slides between 6dp dots; read in draw. */
@Composable
private fun FreshPageDots(pagerState: PagerState, ink: Color) {
    val pages = pagerState.pageCount
    if (pages < 2) return
    val scope = rememberCoroutineScope()
    val description = "Page ${pagerState.currentPage + 1} of $pages"
    val nextPageLabel =
        stringResource(R.string.accessibility_pager_dots_navigate_to_next_page_action)
    Spacer(
        Modifier.height(FooterHeight)
            .width(6.dp * pages + 10.dp + 6.dp * (pages - 1))
            .semantics { contentDescription = description }
            .clickable(onClickLabel = nextPageLabel) {
                scope.launch {
                    pagerState.animateScrollToPage((pagerState.currentPage + 1) % pages)
                }
            }
            .drawBehind {
                val position =
                    (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                        .coerceIn(0f, pages - 1f)
                val d = 6.dp.toPx()
                val stretch = 10.dp.toPx()
                val y = (size.height - d) / 2
                val radius = CornerRadius(d / 2)
                val rtl = layoutDirection == LayoutDirection.Rtl
                var x = 0f
                repeat(pages) { page ->
                    // 1 on the current page, sliding to the neighbour as the pager moves.
                    val weight = (1f - abs(position - page)).coerceIn(0f, 1f)
                    val width = d + stretch * weight
                    val left = if (rtl) size.width - x - width else x
                    drawRoundRect(
                        ink.copy(alpha = ink.alpha * (.3f + .7f * weight)),
                        Offset(left, y),
                        Size(width, d),
                        radius,
                    )
                    x += width + d
                }
            }
    )
}

