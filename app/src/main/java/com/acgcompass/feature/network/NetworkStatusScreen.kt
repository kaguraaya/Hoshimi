package com.acgcompass.feature.network

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.acgcompass.core.designsystem.PrismCard
import com.acgcompass.core.ui.AcgScreenScaffold
import com.acgcompass.core.ui.ScreenContentPadding
import com.acgcompass.domain.connectivity.NetworkCheckItem
import com.acgcompass.domain.connectivity.NetworkCheckResult
import com.acgcompass.domain.connectivity.NetworkCheckState
import com.acgcompass.feature.tasks.relativeTime

@Composable
fun NetworkStatusRoute(onBack: () -> Unit, viewModel: NetworkStatusViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    NetworkStatusScreen(
        state = state,
        now = System.currentTimeMillis(),
        onBack = onBack,
        onRunChecks = viewModel::runChecks,
    )
}

/**
 * 设置 → 网络状况：公共作品资料、Staff 与角色、公共短评、登录页、个人同步、另一个 API 地址、其它评分源，
 * 每项单独检测、单独显示结果、访问的地址和平时最近的情况；连不上时写明哪些功能还能用。
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun NetworkStatusScreen(
    state: NetworkStatusUiState,
    now: Long,
    onBack: () -> Unit,
    onRunChecks: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AcgScreenScaffold(
        title = "网络状况",
        modifier = modifier,
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = ScreenContentPadding.lazyList(innerPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "intro") { Intro(state, now, onRunChecks) }
            state.suggestion?.let { text ->
                item(key = "suggestion") {
                    Text(
                        text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            items(state.items, key = { it.name }) { item ->
                CheckCard(
                    item = item,
                    result = state.results[item],
                    recent = recentLine(item.capability?.let(state.recent::get), now),
                )
            }
        }
    }
}

@Composable
private fun Intro(state: NetworkStatusUiState, now: Long, onRunChecks: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Hoshimi 的几项功能走不同的地址：作品资料和 Staff 跟随 API 地址设置，短评固定从 next.bgm.tv 获取，" +
                "登录走登录中转服务。这里分别检测每一项，只发很少几个请求，结果只说明这台设备现在的网络情况。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onRunChecks, enabled = !state.running) {
                Text(
                    when {
                        state.running -> "检测中…"
                        state.lastCheckedAt == null -> "开始检测"
                        else -> "重新检测"
                    },
                )
            }
            state.lastCheckedAt?.let {
                Text(
                    "上次检测：${relativeTime(it, now)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun CheckCard(item: NetworkCheckItem, result: NetworkCheckResult?, recent: String?) {
    PrismCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(item.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                result?.let { StateBadge(it.state) }
            }
            val detail = result?.detail ?: "还没检测"
            Text(
                detail,
                style = MaterialTheme.typography.bodyMedium,
                color = if (result?.state == NetworkCheckState.FAILED) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
            val target = listOfNotNull(result?.host, result?.route).joinToString(" · ")
            if (target.isNotEmpty()) {
                Text(
                    "访问：$target",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            recent?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (result?.state == NetworkCheckState.FAILED || item == NetworkCheckItem.ALTERNATE) {
                Text(
                    item.fallbackHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun StateBadge(state: NetworkCheckState) {
    val scheme = MaterialTheme.colorScheme
    val (container, content) = when (state) {
        NetworkCheckState.RUNNING -> scheme.primaryContainer to scheme.onPrimaryContainer
        NetworkCheckState.OK -> scheme.secondaryContainer to scheme.onSecondaryContainer
        NetworkCheckState.FAILED -> scheme.errorContainer to scheme.onErrorContainer
        NetworkCheckState.SKIPPED -> scheme.surfaceContainerHighest to scheme.onSurfaceVariant
    }
    Surface(color = container, contentColor = content, shape = CircleShape) {
        Text(
            state.badgeText(),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}
