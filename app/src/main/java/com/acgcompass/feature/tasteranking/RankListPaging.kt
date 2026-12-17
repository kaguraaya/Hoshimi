package com.acgcompass.feature.tasteranking

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

/**
 * 列表滑到离底部还有 [ahead] 行时调一次 [onLoadMore]。列表变长（[size] 变了）后重新判断：
 * 一屏能放下的很短的列表也会接着加载，直到填满或没有更多。
 */
@Composable
internal fun LoadMoreWhenNearEnd(listState: LazyListState, size: Int, onLoadMore: () -> Unit, ahead: Int = LOAD_AHEAD) {
    LaunchedEffect(listState, size) {
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount > 0 && last >= info.totalItemsCount - 1 - ahead
        }
            .distinctUntilChanged()
            .filter { it }
            .collect { onLoadMore() }
    }
}

/** 列表最下面：正在往下排时转圈；作品库里的都排完了时说一声，并给补充作品库的按钮。 */
@Composable
internal fun RankListFooter(state: TasteRankingUiState, onExpandPool: () -> Unit) {
    when {
        state.loadingMore -> Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            Text(
                "正在接着往下排…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        state.reachedEnd && state.visible.isNotEmpty() -> Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "作品库里的作品都排完了",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (state.expansion?.running != true) {
                FilledTonalButton(onClick = onExpandPool) { Text("从 Bangumi 补充 1000 部，接着往下排") }
            }
        }
        else -> Unit
    }
}

/** 离底部还有几行就开始加载，滑到底时新的一页已经排好。 */
private const val LOAD_AHEAD = 10
