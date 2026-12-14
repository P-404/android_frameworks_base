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

package com.android.systemui.qs.panels.ui.compose.infinitegrid

import android.graphics.Bitmap
import android.os.SystemClock
import android.text.format.DateUtils
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.android.compose.animation.Expandable
import com.android.compose.animation.rememberExpandableController
import com.android.systemui.animation.Expandable
import com.android.systemui.animation.TransitionAnimator.Companion.dynamicTargetResolutionEnabled
import com.android.systemui.qs.fresh.FreshColors
import com.android.systemui.qs.fresh.FreshIcon
import com.android.systemui.qs.fresh.FreshSymbol
import com.android.systemui.qs.fresh.FreshVerticalScroll
import com.android.systemui.qs.fresh.PressSpec
import com.android.systemui.qs.fresh.ReleaseSpec
import com.android.systemui.qs.fresh.freshColors
import com.android.systemui.qs.panels.ui.viewmodel.TileViewModel
import com.android.systemui.qs.tiles.SmartTile
import com.android.systemui.qs.tiles.SmartTile.Card
import com.android.systemui.qs.tiles.SmartTile.LiveItem
import com.android.systemui.qs.tiles.SmartTile.SmartState
import com.android.systemui.res.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay

/*
 * The design's 2x2 device tile as a live widget: one card at a time (earbuds, weather, next alarm,
 * phone battery), swiped up and down inside the tile, with its own dots. Past the first or last
 * card the drag is the shade's again (FreshVerticalScroll); sideways it is the QS pager's.
 */

private val SmartTileShape = RoundedCornerShape(32.dp)

/**
 * The card both copies of the tile (collapsed and expanded Quick Settings) show, so the one that
 * appears in a transition opens on the card the other was left on.
 */
private val sharedCard = mutableStateOf<Card?>(null)

@Composable
fun FreshSmartTile(tile: TileViewModel, modifier: Modifier = Modifier) {
    val smartTile = tile.qsTile as? SmartTile
    val state by
        produceState(tile.currentState as? SmartState, tile) {
            tile.state.collect { value = it as? SmartState }
        }
    val cards = state?.cards ?: listOf(Card.Battery)
    val colors = freshColors()
    val view = LocalView.current
    val pager =
        rememberPagerState(cards.indexOf(sharedCard.value).coerceAtLeast(0)) { cards.size }
    val currentCards by rememberUpdatedState(cards)

    // The shade lets vertical drags on the tile scroll its cards while they can scroll that way.
    val scrollKey = remember { Any() }
    val scrollable = cards.size > 1
    val canScroll = remember(pager) {
        FreshVerticalScroll.CanScroll { forward ->
            if (forward) pager.canScrollForward else pager.canScrollBackward
        }
    }
    DisposableEffect(scrollKey) { onDispose { FreshVerticalScroll.remove(scrollKey) } }

    // A newly connected pair of earbuds or a newly started live activity comes into view;
    // otherwise the shown card stays put as others come and go.
    val previousCards = remember { HashSet(cards) }
    LaunchedEffect(cards) {
        val arrived = cards.firstOrNull { (it == Card.Buds || it is Card.Live) && it !in previousCards }
        val target = arrived ?: sharedCard.value ?: cards[0]
        previousCards.clear()
        previousCards.addAll(cards)
        val index = cards.indexOf(target).coerceAtLeast(0)
        if (index != pager.currentPage && !pager.isScrollInProgress) pager.scrollToPage(index)
    }
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }
            .collect { page ->
                val card = currentCards.getOrNull(page) ?: return@collect
                sharedCard.value = card
                smartTile?.shownCard = card
            }
    }
    LaunchedEffect(pager) {
        snapshotFlow { sharedCard.value }
            .collect { card ->
                val index = currentCards.indexOf(card)
                if (index >= 0 && index != pager.settledPage && !pager.isScrollInProgress) {
                    pager.scrollToPage(index)
                }
            }
    }

    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by
        animateFloatAsState(
            if (pressed) .96f else 1f,
            if (pressed) PressSpec else ReleaseSpec,
            label = "SmartTilePress",
        )
    val expandable =
        if (dynamicTargetResolutionEnabled()) tile.expandable
        else remember { Expandable(mutableSetOf()) }
    val label = stringResource(R.string.smart_tile_label)
    val position =
        stringResource(R.string.smart_tile_card_position, pager.currentPage + 1, cards.size)
    Expandable(
        expandable = expandable,
        controller = rememberExpandableController(color = { colors.surface }, shape = SmartTileShape),
        modifier =
            modifier
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                }
                .fillMaxSize()
                .semantics {
                    contentDescription = label
                    stateDescription = position
                },
        onClick = click@{ e ->
            val card = currentCards.getOrNull(pager.currentPage) ?: return@click
            smartTile?.click(card, e, view)
        },
        onClickLabel = label,
        interactionSource = interaction,
        useModifierBasedImplementation = true,
        defaultMinSize = false,
    ) {
        Box(
            Modifier.fillMaxSize().onGloballyPositioned { coordinates ->
                val bounds = coordinates.boundsInWindow()
                FreshVerticalScroll.update(
                    scrollKey,
                    if (scrollable && coordinates.isAttached) {
                        android.graphics.RectF(bounds.left, bounds.top, bounds.right, bounds.bottom)
                    } else {
                        null
                    },
                    canScroll,
                )
            }
        ) {
            VerticalPager(
                pager,
                Modifier.fillMaxSize(),
                userScrollEnabled = scrollable,
                key = { cards.getOrNull(it)?.id ?: Card.Battery.id },
            ) { page ->
                val s = state
                SmartCard(cards.getOrElse(page) { Card.Battery }, s, colors, scrollable)
            }
            if (cards.size > 1) {
                SmartDots(
                    pager,
                    colors.ink,
                    Modifier.align(Alignment.CenterEnd).padding(end = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun SmartCard(card: Card, state: SmartState?, colors: FreshColors, dots: Boolean) {
    Column(
        // Clear of the dots on the end side.
        Modifier.fillMaxSize().padding(start = 12.dp, top = 12.dp, bottom = 12.dp)
            .padding(end = if (dots) 22.dp else 12.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // Every card leads with its subject, large and free-standing, in the same box.
        val visual = Modifier.padding(start = 4.dp, top = 2.dp).size(56.dp)
        val ink = colors.ink
        when (card) {
            Card.Weather -> {
                val image = state?.weatherImage
                // Google's own icon (as on the lockscreen) when smartspace sent one.
                if (image != null) LiveImage(image, false, ink, visual)
                else WeatherGlyph(state?.weatherIcon ?: 0, ink, visual)
            }
            Card.Buds -> FreshIcon(FreshSymbol.Buds, { ink }, visual.padding(2.dp))
            Card.Alarm -> FreshIcon(FreshSymbol.Alarm, { ink }, visual.padding(2.dp))
            Card.Battery -> FreshIcon(FreshSymbol.Battery, { ink }, visual.padding(2.dp))
            is Card.Live -> LiveVisual(state?.liveItem(card), ink, visual)
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp).padding(bottom = 4.dp)) {
            when (card) {
                Card.Buds -> BudsCard(state, colors)
                Card.Weather -> WeatherCard(state, colors)
                Card.Alarm -> AlarmCard(state, colors)
                Card.Battery -> BatteryCard(state, colors)
                is Card.Live -> LiveCard(state?.liveItem(card), colors)
            }
        }
    }
}

@Composable
private fun Title(text: String, colors: FreshColors) {
    Text(
        text,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Medium,
        color = colors.ink,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun Big(text: String, colors: FreshColors) {
    Text(
        text,
        fontSize = 30.sp,
        lineHeight = 34.sp,
        fontWeight = FontWeight.Medium,
        color = colors.ink,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun Detail(text: String, colors: FreshColors, maxLines: Int = 1) {
    Text(
        text,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        color = colors.secondary,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun BudsCard(state: SmartState?, colors: FreshColors) {
    Title(state?.budsName.orEmpty(), colors)
    val left = state?.budsLeft ?: -1
    val right = state?.budsRight ?: -1
    val case = state?.budsCase ?: -1
    val overall = state?.budsOverall ?: -1
    if (left < 0 && right < 0 && case < 0) {
        if (overall >= 0) {
            Spacer(Modifier.height(8.dp))
            LevelRow("", overall, colors)
        } else {
            Detail(stringResource(R.string.smart_tile_buds_connected), colors)
        }
        return
    }
    Spacer(Modifier.height(8.dp))
    LevelRow(stringResource(R.string.smart_tile_left), left, colors)
    Spacer(Modifier.height(6.dp))
    LevelRow(stringResource(R.string.smart_tile_right), right, colors)
    if (case >= 0) {
        Spacer(Modifier.height(6.dp))
        LevelRow(stringResource(R.string.smart_tile_case), case, colors)
    }
}

/** The design's BudBattery: side label, a 4dp level bar, the percentage. */
@Composable
private fun LevelRow(side: String, percent: Int, colors: FreshColors) {
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (side.isNotEmpty()) {
            Text(
                side,
                Modifier.width(if (side.length > 1) 28.dp else 8.dp),
                fontSize = 11.sp,
                lineHeight = 14.sp,
                color = colors.secondary,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
        LevelBar(percent, colors, Modifier.weight(1f))
        Text(
            if (percent >= 0) "$percent%" else "—",
            Modifier.width(30.dp),
            fontSize = 11.sp,
            lineHeight = 14.sp,
            color = colors.secondary,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
            maxLines = 1,
        )
    }
}

@Composable
private fun LevelBar(percent: Int, colors: FreshColors, modifier: Modifier = Modifier) {
    val level = (percent.coerceAtLeast(0) / 100f).coerceIn(0f, 1f)
    Spacer(
        modifier.height(4.dp).drawBehind {
            val r = CornerRadius(size.height / 2)
            drawRoundRect(colors.ink.copy(alpha = .16f), cornerRadius = r)
            if (level > 0f) {
                drawRoundRect(
                    colors.ink,
                    size = Size(size.width * level, size.height),
                    cornerRadius = r,
                )
            }
        }
    )
}

@Composable
private fun WeatherCard(state: SmartState?, colors: FreshColors) {
    val temperature = state?.weatherTemperature
    Big(if (temperature != null) "$temperature°" else "—", colors)
    Detail(
        state?.weatherDescription?.takeIf { it.isNotBlank() }
            ?: stringResource(R.string.smart_tile_weather),
        colors,
        maxLines = 2,
    )
}

@Composable
private fun AlarmCard(state: SmartState?, colors: FreshColors) {
    Big(state?.alarmTime.orEmpty(), colors)
    Detail(state?.alarmDay ?: stringResource(R.string.smart_tile_alarm), colors)
}

@Composable
private fun BatteryCard(state: SmartState?, colors: FreshColors) {
    val level = state?.batteryLevel ?: -1
    Big(if (level >= 0) "$level%" else "—", colors)
    Spacer(Modifier.height(6.dp))
    LevelBar(level, colors, Modifier.fillMaxWidth())
    Spacer(Modifier.height(6.dp))
    Detail(
        when {
            state == null -> stringResource(R.string.smart_tile_battery)
            state.batteryCharging -> stringResource(R.string.smart_tile_charging)
            state.batterySaver -> stringResource(R.string.smart_tile_battery_saver)
            state.batteryEstimate != null -> state.batteryEstimate!!
            else -> stringResource(R.string.smart_tile_battery)
        },
        colors,
    )
}

private fun SmartState.liveItem(card: Card.Live): LiveItem? = live.firstOrNull { it.key == card.key }

/** A live card's lead: the match's two sides, or the app's or the card's own icon. */
@Composable
private fun LiveVisual(item: LiveItem?, ink: Color, modifier: Modifier) {
    val versus = item?.versus
    if (versus != null) {
        // Wider than the other cards' icon box: same height, both sides.
        Row(
            Modifier.padding(start = 4.dp, top = 2.dp).height(56.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            LiveImage(versus.firstIcon, false, ink, Modifier.size(44.dp))
            LiveImage(versus.secondIcon, false, ink, Modifier.size(44.dp))
        }
        return
    }
    // The same inset as the other cards' icons (FreshIcon's 2dp), so they line up.
    LiveImage(item?.icon, item?.iconTint ?: false, ink, modifier.padding(2.dp))
}

@Composable
private fun LiveImage(bitmap: Bitmap?, tint: Boolean, ink: Color, modifier: Modifier) {
    if (bitmap == null) {
        Spacer(modifier)
        return
    }
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    Image(
        image,
        contentDescription = null,
        modifier = modifier,
        contentScale = ContentScale.Fit,
        // Smartspace's images can be small (63px): enlarged with the smoothest filtering.
        filterQuality = FilterQuality.High,
        colorFilter = if (tint) ColorFilter.tint(ink) else null,
    )
}

@Composable
private fun LiveCard(item: LiveItem?, colors: FreshColors) {
    if (item == null) return
    val versus = item.versus
    if (versus != null) {
        // The score large, the match's state under it.
        Big(
            listOf(versus.firstText, versus.secondText)
                .map { it?.takeIf { t -> t.isNotBlank() } ?: "–" }
                .joinToString("  –  "),
            colors,
        )
        item.title?.let { Detail(it, colors) }
        item.text?.let { Detail(it, colors) }
        return
    }
    val big =
        item.critical
            ?: if (item.chronometerBase != SmartTile.NO_CHRONOMETER) {
                chronometer(item.chronometerBase, item.countDown)
            } else {
                null
            }
    if (big != null) Big(big, colors)
    item.title?.let { Title(it, colors) }
    item.text?.let { Detail(it, colors, maxLines = if (big == null) 2 else 1) }
    if (item.progress != SmartTile.NO_PROGRESS) {
        Spacer(Modifier.height(8.dp))
        // Indeterminate: the bar's track only.
        LevelBar(
            if (item.progress < 0f) 0 else (item.progress * 100).toInt().coerceAtLeast(1),
            colors,
            Modifier.fillMaxWidth(),
        )
    } else if (big == null) {
        item.detail?.let { Detail(it, colors) }
    }
}

/** A running time: elapsed since [base], or left until it ([countDown]); ticks every second. */
@Composable
private fun chronometer(base: Long, countDown: Boolean): String {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(base) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            delay(1000L - now % 1000L)
        }
    }
    val millis = if (countDown) base - now else now - base
    return DateUtils.formatElapsedTime(millis.coerceAtLeast(0L) / 1000L)
}

/** The tile's own page dots, in a column: the active one a 10dp pill that slides with the swipe. */
@Composable
private fun SmartDots(pager: PagerState, ink: Color, modifier: Modifier = Modifier) {
    val pages = pager.pageCount
    Spacer(
        modifier.size(width = 5.dp, height = (5 * pages + 5 + 4 * (pages - 1)).dp).drawBehind {
            val d = 5.dp.toPx()
            val gap = 4.dp.toPx()
            val pill = 10.dp.toPx()
            val position =
                (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, pages - 1f)
            var y = 0f
            for (i in 0 until pages) {
                // How much of the pill is on dot i; it is split between two neighbours mid-swipe,
                // so the row keeps its width.
                val on = (1f - abs(position - i)).coerceIn(0f, 1f)
                val h = d + (pill - d) * on
                drawRoundRect(
                    ink.copy(alpha = .3f + .7f * on),
                    topLeft = Offset(0f, y),
                    size = Size(d, h),
                    cornerRadius = CornerRadius(d / 2),
                )
                y += h + gap
            }
        }
    )
}

/** Weather condition glyphs, drawn on a 24-unit grid, in their own layer (gaps are cut out). */
@Composable
private fun WeatherGlyph(icon: Int, tint: Color, modifier: Modifier) {
    val hole = Color.Black
    Spacer(
        modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawBehind {
            scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero) {
                when (icon) {
                    1 -> sun(tint, Offset(12f, 12f), 1f)
                    2 -> moon(tint, Offset(12f, 12f), 1f)
                    3, 5 -> {
                        sun(tint, Offset(9f, 9f), .7f)
                        cloud(tint, hole, Offset(2.5f, 3f), .8f)
                    }
                    4, 6 -> {
                        moon(tint, Offset(9f, 9f), .7f)
                        cloud(tint, hole, Offset(2.5f, 3f), .8f)
                    }
                    10 -> lines(tint, listOf(4f to 20f, 4f to 20f, 6f to 18f, 4f to 20f))
                    11, 12, 13, 14, 15 -> {
                        cloud(tint, null, Offset(0f, -3f), 1f)
                        for (x in listOf(8f, 12f, 16f)) {
                            drawLine(tint, Offset(x, 17.5f), Offset(x - 1.5f, 21.5f), 1.8f,
                                StrokeCap.Round)
                        }
                    }
                    16, 17, 18 -> {
                        cloud(tint, null, Offset(0f, -3f), 1f)
                        val bolt =
                            Path().apply {
                                moveTo(13f, 15f)
                                lineTo(9.5f, 19.5f)
                                lineTo(12f, 19.5f)
                                lineTo(10.5f, 23f)
                                lineTo(14.5f, 18f)
                                lineTo(12f, 18f)
                                lineTo(13.5f, 15f)
                                close()
                            }
                        drawPath(bolt, tint)
                    }
                    19, 20, 21, 22, 23, 24, 25, 26, 27, 31 -> {
                        cloud(tint, null, Offset(0f, -3f), 1f)
                        for ((x, y) in listOf(8f to 18.5f, 12f to 20.5f, 16f to 18.5f)) {
                            drawCircle(tint, 1.3f, Offset(x, y))
                        }
                    }
                    28, 29, 30 -> lines(tint, listOf(3f to 15f, 3f to 21f, 3f to 12f))
                    else -> cloud(tint, null, Offset.Zero, 1f)
                }
            }
        }
    )
}

private fun DrawScope.sun(tint: Color, center: Offset, s: Float) {
    drawCircle(tint, 4.2f * s, center)
    for (i in 0 until 8) {
        val a = i * PI / 4
        val dx = cos(a).toFloat()
        val dy = sin(a).toFloat()
        drawLine(
            tint,
            center + Offset(dx, dy) * (6.5f * s),
            center + Offset(dx, dy) * (9f * s),
            1.8f * s,
            StrokeCap.Round,
        )
    }
}

private fun DrawScope.moon(tint: Color, center: Offset, s: Float) {
    val r = 8f * s
    val disc = Path().apply { addOval(Rect(center, r)) }
    val bite = Path().apply { addOval(Rect(center + Offset(4.5f, -3.5f) * s, 6.5f * s)) }
    drawPath(Path.combine(PathOperation.Difference, disc, bite), tint)
}

/** A cloud filling 3..21 x 5.5..19.5 at scale 1, moved by [offset]; [hole] outlines it first. */
private fun DrawScope.cloud(tint: Color, hole: Color?, offset: Offset, s: Float) {
    translate(offset.x + 12f * (1f - s), offset.y + 14f * (1f - s)) {
        scale(s, s, pivot = Offset.Zero) {
            if (hole != null) cloudShape(hole, 1.6f, BlendMode.Clear)
            cloudShape(tint, 0f, BlendMode.SrcOver)
        }
    }
}

private fun DrawScope.cloudShape(color: Color, grow: Float, mode: BlendMode) {
    // A base with fully round ends, two puffs on it.
    drawCircle(color, 4.2f + grow, Offset(9f, 12.2f), blendMode = mode)
    drawCircle(color, 5f + grow, Offset(14.5f, 10.5f), blendMode = mode)
    drawRoundRect(
        color,
        topLeft = Offset(3f - grow, 12f - grow),
        size = Size(18f + 2 * grow, 7.5f + 2 * grow),
        cornerRadius = CornerRadius(3.75f + grow),
        blendMode = mode,
    )
}

private fun DrawScope.lines(tint: Color, spans: List<Pair<Float, Float>>) {
    val top = 12f - (spans.size - 1) * 2.5f
    spans.forEachIndexed { i, (from, to) ->
        val y = top + i * 5f
        drawLine(tint, Offset(from, y), Offset(to, y), 2f, StrokeCap.Round)
    }
}

