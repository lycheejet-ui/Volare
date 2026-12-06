package com.kingzcheung.xime.ui.keyboard

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kingzcheung.xime.data.EmojiCandidateLexicon
import com.kingzcheung.xime.data.EmojiCategory
import com.kingzcheung.xime.data.EmojiData
import com.kingzcheung.xime.data.RecentUsageStore
import kotlinx.coroutines.launch

@Composable
fun EmojiKeyboardLayout(
    onEmojiSelect: (String) -> Unit,
    onBack: () -> Unit,
    backgroundColor: Color,
    textColor: Color,
    accentColor: Color,
    bottomPaddingDp: Int = 0,
    modifier: Modifier = Modifier,
    onHapticFeedback: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val allCategories = remember { EmojiData.categories }
    var recentEmojis by remember {
        mutableStateOf(RecentUsageStore.get(context, RecentUsageStore.KEY_RECENT_EMOJIS))
    }
    var favoriteEmojis by remember {
        mutableStateOf(RecentUsageStore.getFavorites(context))
    }
    val categories = remember(allCategories, recentEmojis, favoriteEmojis) {
        listOf(
            EmojiCategory(name = "最近使用", icon = "🕘", emojis = recentEmojis),
            EmojiCategory(name = "收藏", icon = "⭐", emojis = favoriteEmojis),
        ) + allCategories
    }
    val defaultBuiltinIndex = 2
    val startOnRecent = remember { recentEmojis.isNotEmpty() }
    val pager = rememberPagerState(
        initialPage = if (!startOnRecent && categories.size > defaultBuiltinIndex) defaultBuiltinIndex else 0,
        pageCount = { categories.size },
    )
    val tabs = rememberLazyListState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(pager.currentPage, categories.size) {
        if (tabs.layoutInfo.visibleItemsInfo.isNotEmpty() &&
            tabs.layoutInfo.visibleItemsInfo.none { it.index == pager.currentPage }) {
            tabs.animateScrollToItem(pager.currentPage.coerceAtMost(categories.lastIndex))
        }
    }
    LaunchedEffect(pager.settledPage) {
        if (pager.settledPage != 0) {
            recentEmojis = RecentUsageStore.get(context, RecentUsageStore.KEY_RECENT_EMOJIS)
        }
    }

    val recordRecent: (String) -> Unit = { emoji ->
        val updated = RecentUsageStore.record(context, RecentUsageStore.KEY_RECENT_EMOJIS, emoji)
        EmojiCandidateLexicon.onEmojiUsed(context, emoji)
        if (pager.settledPage != 0) recentEmojis = updated
    }
    val toggleFav: (String) -> Unit = { emoji ->
        onHapticFeedback?.invoke()
        val updated = RecentUsageStore.toggleFavorite(context, emoji)
        val added = emoji in updated && emoji !in favoriteEmojis
        favoriteEmojis = updated
        Toast.makeText(context, if (added) "已收藏 $emoji" else "已取消收藏", Toast.LENGTH_SHORT).show()
    }

    Box(
        modifier
            .fillMaxSize()
            .keyboardPanelBackground(backgroundColor)
            .padding(bottom = bottomPaddingDp.dp),
    ) {
        Column(Modifier.fillMaxSize()) {
            ExpressionPanelBar(textColor, { onEmojiSelect("delete") }, leadingTabs = {}) {
                LazyRow(
                    Modifier.weight(1f).testTag("emoji-categories"),
                    state = tabs,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    itemsIndexed(categories) { index, category ->
                        ExpressionTab(
                            category.icon,
                            index == pager.currentPage,
                            textColor,
                            accentColor,
                            Modifier.testTag("emoji-category:$index"),
                            description = category.name,
                        ) {
                            onHapticFeedback?.invoke()
                            scope.launch { pager.animateScrollToPage(index) }
                        }
                    }
                }
            }
            HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth().testTag("emoji-pages")) { page ->
                val category = categories[page]
                BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 4.dp)) {
                    val grid = emojiGridGeometry(maxWidth.value, maxHeight.value)
                    if (category.emojis.isEmpty()) {
                        PanelEmptyHint("暂无表情记录", textColor, Modifier.fillMaxSize())
                    } else {
                        val rows = remember(category.emojis, grid.columns) { category.emojis.chunked(grid.columns) }
                        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            items(rows) { row ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    row.forEach { emoji ->
                                        EmojiButton(
                                            emoji = emoji,
                                            onClick = {
                                                recordRecent(emoji)
                                                onEmojiSelect(emoji)
                                            },
                                            modifier = Modifier.weight(1f).height(grid.rowHeightDp.dp),
                                            cellHeightDp = grid.rowHeightDp,
                                            onLongClick = { toggleFav(emoji) },
                                        )
                                    }
                                    repeat(grid.columns - row.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun EmojiButton(
    emoji: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    cellHeightDp: Float? = null,
    onLongClick: (() -> Unit)? = null,
) {
    Box(
        modifier = modifier
            .then(if (cellHeightDp == null) Modifier.aspectRatio(1f) else Modifier)
            .clip(RoundedCornerShape(4.dp))
            .tolerantClick(onLongClick = onLongClick, onClick = onClick)
            .keyGlow(Modifier.clip(RoundedCornerShape(4.dp)), liquid = false),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = emoji,
            fontSize = (cellHeightDp?.let { (it * 0.45f).coerceIn(22f, 36f) } ?: 22f).sp,
            textAlign = TextAlign.Center,
        )
    }
}
