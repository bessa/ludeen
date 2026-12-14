/*
 * Quiblo — a free, open source IPTV player.
 * Copyright (C) 2026 The Quiblo Authors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package dev.quiblo.tv.ui.browse

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import coil3.compose.SubcomposeAsyncImage
import dev.quiblo.core.common.cleanedForDisplay
import dev.quiblo.core.model.Category
import dev.quiblo.core.model.Channel
import dev.quiblo.core.model.MediaKind
import dev.quiblo.feature.browse.BrowseViewModel
import dev.quiblo.feature.browse.di.browseParams
import dev.quiblo.tv.R
import dev.quiblo.tv.ui.common.AmbientRequest
import dev.quiblo.tv.ui.common.LocalAmbientSink
import dev.quiblo.tv.ui.common.LocalTvBarFocus
import dev.quiblo.tv.ui.common.LocalTvReturn
import dev.quiblo.tv.ui.common.insistOnFocus
import dev.quiblo.tv.ui.live.TvCategoryRail
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

/**
 * Movies and Series as three panes: the provider's categories down the left, every title of the
 * chosen one in the middle, and the focused title's details on the right.
 *
 * **Every title, which is why it exists.** The shelves read the first forty of each category
 * (`BrowseScope.CATEGORY_ROWS`) and had no way to the rest; a category of three thousand films
 * showed forty of them. The middle list is the paged catalogue filtered to one category, the
 * same query the phone's grid uses, so it reaches the last title of any size of category while
 * holding only the pages near the screen.
 *
 * **The list follows the rail after a pause, not on every step.** Resting on a category for
 * [CATEGORY_SETTLE_MILLIS] loads it, and a press loads it at once. Following focus outright would
 * issue a query per category the remote passed over on its way down the rail.
 */
@Composable
fun TvVodBrowser(
    kind: MediaKind,
    /** Hands over the loaded list, not just the item: the player needs it to zap. */
    onPlay: (List<Channel>, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val viewModel: BrowseViewModel = koinViewModel(
        // not display text: a Koin scope key, never rendered.
        key = "tv-vod-${kind.name}",
        parameters = { browseParams(kind) },
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val titles = viewModel.pagedItems.collectAsLazyPagingItems()

    // The room is lit by the backdrop behind the details pane, not by colours left over from a
    // poster focused on another tab.
    val ambientSink = LocalAmbientSink.current
    LaunchedEffect(Unit) { ambientSink(AmbientRequest.None) }

    // The rail row the remote rests on, applied once it has rested. Wrapped, because null is a
    // real answer ("All") and "nothing pending" has to be told apart from it.
    var pending by remember { mutableStateOf<PendingCategory?>(null) }
    LaunchedEffect(pending) {
        val wanted = pending ?: return@LaunchedEffect
        delay(CATEGORY_SETTLE_MILLIS)
        if (wanted.title != state.selectedCategory) viewModel.selectCategory(wanted.title)
    }

    // Forgotten with the category, so the pane never describes a title from the previous one.
    var focusedTile by remember(state.selectedCategory) { mutableStateOf<TvTile?>(null) }
    // Before the remote reaches the list, the details pane describes its first title.
    val firstTitle = titles.itemSnapshotList.items.firstOrNull()
    val described = focusedTile ?: firstTitle?.let { TvTile(it) }

    if (state.isLoading) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = Color.White)
        }
        return
    }

    val allLabel = stringResource(R.string.tv_vod_category_all)
    val selected = state.categories.firstOrNull { it.title == state.selectedCategory }
    val heading = when {
        selected == null -> allLabel
        selected.displayTitle == Category.UNGROUPED_TITLE -> stringResource(R.string.tv_category_ungrouped)
        else -> selected.displayTitle
    }
    val count = selected?.itemCount ?: state.categories.sumOf { it.itemCount }.takeIf { it > 0 }

    /*
     * Back walks up a level at a time (Ludeen): from a title to its category in the rail, from
     * the rail to this tab on the bar, and only from the bar does the shell's Back go Home.
     * Registered after the shell's handler, so while enabled it is the one that answers.
     */
    val hasRail = state.categories.size > 1
    val railState = rememberLazyListState()
    val railSelected = remember { FocusRequester() }
    val focusBar = LocalTvBarFocus.current
    val scope = rememberCoroutineScope()
    var listHasFocus by remember { mutableStateOf(false) }
    var railHasFocus by remember { mutableStateOf(false) }
    BackHandler(enabled = listHasFocus) {
        if (!hasRail) {
            focusBar()
            return@BackHandler
        }
        val row = state.selectedCategory
            ?.let { wanted -> state.categories.indexOfFirst { it.title == wanted } + 1 }
            ?.takeIf { it > 0 } ?: 0
        scope.launch {
            if (railState.layoutInfo.visibleItemsInfo.none { it.index == row }) railState.scrollToItem(row)
            railSelected.insistOnFocus()
        }
    }
    BackHandler(enabled = railHasFocus) { focusBar() }

    Row(
        modifier = modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(PANE_GAP),
    ) {
        // Only when there is a choice to make: a provider with one category, or a catalogue whose
        // categories the viewer collapsed in Settings, gets the room for its titles instead.
        if (hasRail) {
            TvCategoryRail(
                categories = state.categories,
                selectedCategory = state.selectedCategory,
                onSelect = { title ->
                    pending = null
                    viewModel.selectCategory(title)
                },
                allLabel = allLabel,
                onFocusCategory = { pending = PendingCategory(it) },
                width = RAIL_WIDTH,
                state = railState,
                selectedFocusRequester = railSelected,
                modifier = Modifier.onFocusChanged { railHasFocus = it.hasFocus },
            )
        }

        Column(
            modifier = Modifier
                .width(LIST_WIDTH)
                .fillMaxHeight()
                .onFocusChanged { listHasFocus = it.hasFocus },
        ) {
            Text(
                text = heading,
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            count?.let {
                Text(
                    text = stringResource(R.string.tv_vod_title_count, it),
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 2.dp, bottom = 10.dp),
                )
            }

            when {
                !state.hasSource -> Message(stringResource(R.string.tv_no_source))
                titles.loadState.refresh !is LoadState.Loading && titles.itemCount == 0 ->
                    Message(stringResource(R.string.tv_vod_category_empty))
                else -> TitleList(
                    titles = titles,
                    selectedCategory = state.selectedCategory,
                    ratings = state.ratings,
                    posters = state.posters,
                    onVisible = viewModel::onPosterVisible,
                    onFocused = { focusedTile = TvTile(it) },
                    onPlay = { index -> onPlay(titles.itemSnapshotList.items, index) },
                )
            }
        }

        TvSidePreview(
            tile = described,
            ratings = state.ratings,
            posters = state.posters,
            preview = viewModel::titlePreview,
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
        )
    }
}

@Composable
@Suppress("LongParameterList")
private fun TitleList(
    titles: androidx.paging.compose.LazyPagingItems<Channel>,
    selectedCategory: String?,
    ratings: Map<String, Double>,
    posters: Map<String, String>,
    onVisible: (Channel) -> Unit,
    onFocused: (Channel) -> Unit,
    onPlay: (Int) -> Unit,
) {
    /*
     * Where the remote was, kept across a film being opened and closed.
     *
     * Saveable, because this screen is destroyed whenever anything opens over the shell, and the
     * shell keeps saved state for it — the same arrangement the shelves rely on. Keyed on the
     * category so another category starts at its top rather than at row 400 of a different list.
     */
    val listState = rememberSaveable(selectedCategory, saver = LazyListState.Saver) { LazyListState() }
    var focusedKey by rememberSaveable(selectedCategory) { mutableStateOf<String?>(null) }
    val returnFocus = remember { FocusRequester() }

    val returning = LocalTvReturn.current
    LaunchedEffect(titles.itemCount > 0) {
        if (titles.itemCount == 0 || focusedKey == null) return@LaunchedEffect
        if (!returning.consume()) return@LaunchedEffect
        returnFocus.insistOnFocus()
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        items(count = titles.itemCount, key = titles.itemKey { it.stableKey }) { index ->
            val channel = titles[index] ?: return@items
            LaunchedEffect(channel.stableKey) { onVisible(channel) }
            TitleRow(
                channel = channel,
                rating = ratings[channel.stableKey],
                artwork = channel.logoUrl?.takeIf(String::isNotBlank) ?: posters[channel.stableKey],
                onFocused = {
                    focusedKey = channel.stableKey
                    onFocused(channel)
                },
                onClick = { onPlay(index) },
                modifier = if (channel.stableKey == focusedKey) Modifier.focusRequester(returnFocus) else Modifier,
            )
        }
    }
}

@Composable
private fun TitleRow(
    channel: Channel,
    rating: Double?,
    artwork: String?,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    LaunchedEffect(isFocused) { if (isFocused) onFocused() }
    val alpha by animateFloatAsState(if (isFocused) 1f else IDLE_ALPHA, label = "titleAlpha")

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (isFocused) Color.White.copy(alpha = 0.14f) else Color.Transparent)
            .border(
                width = if (isFocused) 2.dp else 0.dp,
                color = if (isFocused) Color.White.copy(alpha = 0.85f) else Color.Transparent,
                shape = RoundedCornerShape(10.dp),
            )
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier = Modifier
                .size(width = THUMB_WIDTH, height = THUMB_HEIGHT)
                .clip(RoundedCornerShape(5.dp))
                .background(Color.White.copy(alpha = 0.08f)),
        ) {
            if (!artwork.isNullOrBlank()) {
                SubcomposeAsyncImage(
                    model = artwork,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alpha = alpha,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = channel.name.cleanedForDisplay(),
                color = Color.White.copy(alpha = alpha),
                fontSize = 17.sp,
                fontWeight = if (isFocused) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            rating?.let {
                Text(
                    text = "★ %.1f".format(it),
                    color = Color.White.copy(alpha = alpha * 0.7f),
                    fontSize = 13.sp,
                )
            }
        }
    }
}

@Composable
private fun Message(text: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = text,
            color = Color.White.copy(alpha = 0.6f),
            style = MaterialTheme.typography.titleMedium,
        )
    }
}

private data class PendingCategory(val title: String?)

private const val CATEGORY_SETTLE_MILLIS = 450L
private const val IDLE_ALPHA = 0.7f
private val RAIL_WIDTH = 260.dp
private val LIST_WIDTH = 400.dp
private val PANE_GAP = 24.dp
private val THUMB_WIDTH = 36.dp
private val THUMB_HEIGHT = 54.dp
