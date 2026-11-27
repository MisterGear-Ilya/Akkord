package dev.akkord.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Тонкий скроллбар в стиле Workbench: не занимает полосу, но даёт понять,
 * где ты находишься в длинном списке. Один стиль для страниц и гридов.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun scrollbarStyle() = LocalScrollbarStyle.current.copy(
    unhoverColor = Color.White.copy(alpha = 0.10f),
    hoverColor = Accent.copy(alpha = 0.55f),
    thickness = 7.dp,
    minimalHeight = 26.dp,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AkkordScrollbar(state: ScrollState, modifier: Modifier = Modifier) {
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(state),
        modifier = modifier,
        style = scrollbarStyle(),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AkkordScrollbar(state: LazyListState, modifier: Modifier = Modifier) {
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(state),
        modifier = modifier,
        style = scrollbarStyle(),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AkkordScrollbar(state: LazyGridState, modifier: Modifier = Modifier) {
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(state),
        modifier = modifier,
        style = scrollbarStyle(),
    )
}
