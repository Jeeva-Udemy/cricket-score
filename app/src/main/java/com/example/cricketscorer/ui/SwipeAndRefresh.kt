package com.example.cricketscorer.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.pullrefresh.PullRefreshIndicator
import androidx.compose.material.pullrefresh.pullRefresh
import androidx.compose.material.pullrefresh.rememberPullRefreshState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

/**
 * Pull down to refresh. The gesture comes from the scrolling content inside, so [content] must
 * be scrollable — also when it only shows an "empty" message.
 */
@OptIn(ExperimentalMaterialApi::class)
@Composable
fun RefreshBox(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val state = rememberPullRefreshState(refreshing = refreshing, onRefresh = onRefresh)
    Box(modifier.fillMaxSize().pullRefresh(state)) {
        content()
        PullRefreshIndicator(
            refreshing = refreshing,
            state = state,
            modifier = Modifier.align(Alignment.TopCenter),
            backgroundColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.primary
        )
    }
}

/**
 * Tab pages that can be swiped left / right. The tab row above stays in charge of [selected]:
 * tapping a tab slides to it, and swiping reports the new page through [onSelect] as soon as it is
 * clear where the swipe goes, so the tab changes colour together with the page.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SwipeTabs(
    selected: Int,
    count: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** Draws the pages beside this one beforehand: smoother, for pages that only show ready data. */
    keepNeighbours: Boolean = false,
    page: @Composable (Int) -> Unit
) {
    val pager = rememberPagerState(initialPage = selected) { count }
    val currentSelected by rememberUpdatedState(selected)
    val currentOnSelect by rememberUpdatedState(onSelect)
    LaunchedEffect(selected) {
        // During a swipe the pager is on its way already; only a tapped tab needs a push.
        if (pager.targetPage != selected) pager.animateScrollToPage(selected)
    }
    LaunchedEffect(pager) {
        // targetPage, not settledPage: that one only changes when the page has stopped moving.
        snapshotFlow { pager.targetPage }.collect { if (it != currentSelected) currentOnSelect(it) }
    }
    HorizontalPager(state = pager, modifier = modifier.fillMaxSize(), beyondBoundsPageCount = if (keepNeighbours) 1 else 0) { page(it) }
}
