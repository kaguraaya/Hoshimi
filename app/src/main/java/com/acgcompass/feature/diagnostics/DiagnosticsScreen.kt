package com.acgcompass.feature.diagnostics

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.acgcompass.core.designsystem.AcgSnackbarHost
import com.acgcompass.core.designsystem.PrismCard
import com.acgcompass.core.ui.AcgScreenScaffold
import com.acgcompass.core.ui.ScreenContentPadding
import kotlinx.coroutines.launch

@Composable
fun DiagnosticsRoute(onBack: () -> Unit, viewModel: DiagnosticsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    DiagnosticsScreen(
        state = state,
        snackbarHostState = snackbar,
        onBack = onBack,
        onToggle = viewModel::onToggle,
        onCopy = { text ->
            clipboard.setText(AnnotatedString(text))
            scope.launch { snackbar.showSnackbar("已复制诊断信息") }
        },
        onShare = { text ->
            val send = Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "Hoshimi 诊断信息")
                .putExtra(Intent.EXTRA_TEXT, text)
            context.startActivity(Intent.createChooser(send, "发送诊断信息"))
        },
    )
}

/**
 * 设置 → 数据安全 → 导出诊断信息：勾选要带上的部分，下面是将要发出的全文，确认后分享或复制。
 * 内容和生成规则见 [DiagnosticsReport]；和完整备份分开，不含任何收藏数据。
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Suppress("LongParameterList") // 页面骨架：状态与回调逐个传入，便于截图测试。
@Composable
fun DiagnosticsScreen(
    state: DiagnosticsUiState,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onToggle: (DiagnosticsSection) -> Unit,
    onCopy: (String) -> Unit,
    onShare: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    AcgScreenScaffold(
        title = "诊断信息",
        modifier = modifier,
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
        },
        snackbarHost = { AcgSnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = ScreenContentPadding.lazyList(innerPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "intro") {
                Text(
                    "遇到问题时，可以把这份信息发给开发者帮忙排查。里面只有版本、运行情况和统计数字，" +
                        "不含账号、Token、Key、短评、作品名和私密收藏，时间只写到日期。发送前可以在下面看到全文。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item(key = "sections") {
                PrismCard(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        DiagnosticsSection.entries.forEach { section ->
                            SectionRow(section, checked = section in state.sections) { onToggle(section) }
                        }
                    }
                }
            }
            item(key = "actions") {
                val text = state.text
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    FilledTonalButton(onClick = { text?.let(onCopy) }, enabled = text != null) { Text("复制") }
                    Button(onClick = { text?.let(onShare) }, enabled = text != null) { Text("分享") }
                }
            }
            item(key = "preview-title") {
                Text("将要发出的内容", style = MaterialTheme.typography.titleMedium)
            }
            item(key = "preview") { Preview(state.text) }
        }
    }
}

/** 将要发出的全文，等宽显示、可选中复制；还没整理好时显示「正在整理…」。 */
@Composable
private fun Preview(text: String?) {
    if (text == null) {
        Text("正在整理…", style = MaterialTheme.typography.bodyMedium)
        return
    }
    PrismCard(modifier = Modifier.fillMaxWidth()) {
        SelectionContainer {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                text.lines().forEach { line ->
                    Text(line, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

@Composable
private fun SectionRow(section: DiagnosticsSection, checked: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = { onClick() })
        Column(Modifier.weight(1f)) {
            Text(section.label, style = MaterialTheme.typography.bodyLarge)
            Text(
                section.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
