@file:Suppress("MatchingDeclarationName") // 文件以组件 AppUpdateDialog 命名，AppUpdateActions 是它的参数

package com.acgcompass.app.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.acgcompass.BuildConfig
import com.acgcompass.core.ui.BlockObscuredTouches
import com.acgcompass.data.update.UpdateCandidate
import com.acgcompass.data.update.UpdateState
import com.acgcompass.data.update.candidateOrNull
import java.util.Locale

/** 更新提示框里的操作。 */
data class AppUpdateActions(
    val onUpdate: (UpdateCandidate) -> Unit,
    val onLater: () -> Unit,
    val onSkip: (UpdateCandidate) -> Unit,
    val onCancelDownload: () -> Unit,
    val onAllowInstall: () -> Unit,
)

/**
 * 发现新版本时的提示框，也显示下载、等待授权、安装和失败。点框外：下载中不关（免得以为取消了），其它时候等同「以后再说」。
 */
@Composable
fun AppUpdateDialog(state: UpdateState, actions: AppUpdateActions) {
    val candidate = state.candidateOrNull() ?: return
    val downloading = state is UpdateState.Downloading || state is UpdateState.Installing
    ShellChoiceDialog(
        icon = Icons.Outlined.SystemUpdate,
        title = "发现新版本 ${candidate.version}",
        onDismissRequest = { if (!downloading) actions.onLater() },
        actions = { UpdateDialogButtons(state, candidate, actions) },
    ) {
        BlockObscuredTouches()
        Text(
            "当前 ${BuildConfig.VERSION_NAME} · 安装包 ${formatMegabytes(candidate.sizeBytes)}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        UpdateDialogBody(state, candidate)
    }
}

@Composable
private fun UpdateDialogBody(state: UpdateState, candidate: UpdateCandidate) {
    when (state) {
        is UpdateState.Downloading -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LinearProgressIndicator(
                progress = { if (state.total > 0) state.done.toFloat() / state.total else 0f },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "正在下载 ${formatMegabytes(state.done)} / ${formatMegabytes(state.total)}",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        is UpdateState.NeedsPermission -> Text(
            "安装包已下载并核对无误。第一次更新需要在系统设置里允许 Hoshimi「安装未知应用」，允许后返回这里会接着安装。",
            style = MaterialTheme.typography.bodyLarge,
        )
        is UpdateState.Installing -> Text(
            "已交给系统安装。安装完成后应用会被系统关闭，再从桌面打开就是新版本。",
            style = MaterialTheme.typography.bodyLarge,
        )
        is UpdateState.Failed -> Text(
            state.message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.error,
        )
        else -> {
            if (candidate.notes.isNotBlank()) {
                Text(
                    candidate.notes,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
                )
            }
            DialogPoint(Icons.Outlined.Verified, "只从本项目的 GitHub 发布页下载；装之前核对文件的 SHA-256、包名、版本和签名，不一致就不装")
        }
    }
}

@Composable
private fun UpdateDialogButtons(state: UpdateState, candidate: UpdateCandidate, actions: AppUpdateActions) {
    val uriHandler = LocalUriHandler.current
    when (state) {
        is UpdateState.Downloading -> TextButton(
            onClick = actions.onCancelDownload,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("取消下载")
        }
        is UpdateState.Installing -> TextButton(
            onClick = actions.onLater,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("关闭") }
        is UpdateState.NeedsPermission -> TwoButtons(
            secondary = "以后再说" to actions.onLater,
            primary = "去允许" to actions.onAllowInstall,
        )
        is UpdateState.Failed -> {
            TwoButtons(secondary = "关闭" to actions.onLater, primary = "重试" to { actions.onUpdate(candidate) })
            TextButton(onClick = { uriHandler.openUri(candidate.pageUrl) }, modifier = Modifier.fillMaxWidth()) {
                Text("到网页下载")
            }
        }
        else -> {
            TwoButtons(secondary = "以后再说" to actions.onLater, primary = "更新" to { actions.onUpdate(candidate) })
            TextButton(onClick = { actions.onSkip(candidate) }, modifier = Modifier.fillMaxWidth()) {
                Text("跳过这个版本")
            }
        }
    }
}

@Composable
private fun TwoButtons(secondary: Pair<String, () -> Unit>, primary: Pair<String, () -> Unit>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        FilledTonalButton(onClick = secondary.second, modifier = Modifier.weight(1f)) { Text(secondary.first) }
        Button(onClick = primary.second, modifier = Modifier.weight(1f)) { Text(primary.first) }
    }
}

private const val BYTES_PER_MEGABYTE = 1024.0 * 1024.0

internal fun formatMegabytes(bytes: Long): String = String.format(Locale.ROOT, "%.1f MB", bytes / BYTES_PER_MEGABYTE)

/** 提示框里「去允许」要用当前页面打开系统设置。 */
@Composable
internal fun rememberAllowInstallAction(open: (android.content.Context) -> Unit): () -> Unit {
    val context = LocalContext.current
    return { open(context) }
}
