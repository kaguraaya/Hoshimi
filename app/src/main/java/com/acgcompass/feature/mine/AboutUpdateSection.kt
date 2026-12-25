@file:Suppress("MatchingDeclarationName") // 文件以组件 AboutUpdateSection 命名，视图模型 AboutUpdateViewModel 只服务它

package com.acgcompass.feature.mine

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Update
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.acgcompass.core.designsystem.FlatSwitch
import com.acgcompass.core.designsystem.IconWell
import com.acgcompass.core.designsystem.NavRow
import com.acgcompass.core.designsystem.RowGroup
import com.acgcompass.core.designsystem.RowGroupDivider
import com.acgcompass.core.designsystem.SectionHeader
import com.acgcompass.core.ui.LocalAppMessenger
import com.acgcompass.data.update.AppUpdateManager
import com.acgcompass.data.update.UpdateState
import com.acgcompass.data.update.candidateOrNull
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject

@HiltViewModel
class AboutUpdateViewModel @Inject constructor(private val manager: AppUpdateManager) : ViewModel() {
    val supported: Boolean get() = manager.supported
    val state = manager.state
    val autoCheck = manager.autoCheck
    val lastCheck = manager.lastCheck
    val manualResult = manager.manualResult

    fun onToggleAutoCheck(enabled: Boolean) = manager.setAutoCheck(enabled)

    /** 有可装的新版本时弹出更新提示框，否则去检查。 */
    fun onCheck() {
        if (manager.state.value.candidateOrNull() != null) manager.showPrompt() else manager.checkNow()
    }
}

/** 关于页「版本更新」：打开应用时检查的开关、手动检查和上次结果。预览包、调试包只说明不检查。 */
@Composable
fun AboutUpdateSection(viewModel: AboutUpdateViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val autoCheck by viewModel.autoCheck.collectAsStateWithLifecycle(initialValue = true)
    val lastCheck by viewModel.lastCheck.collectAsStateWithLifecycle(initialValue = null)
    val showMessage by rememberUpdatedState(LocalAppMessenger.current)
    LaunchedEffect(viewModel) { viewModel.manualResult.collect { showMessage(it) } }
    SectionHeader("版本更新")
    RowGroup {
        if (!viewModel.supported) {
            NavRow(
                title = "这个版本不自动更新",
                supporting = "预览包和调试包不检查新版本；正式版从 GitHub 发布页安装",
                onClick = null,
                leading = { IconWell(Icons.Outlined.SystemUpdate) },
                trailing = null,
            )
            return@RowGroup
        }
        NavRow(
            title = "打开应用时检查新版本",
            supporting = "只访问本项目的 GitHub 发布页，不带账号信息；有新版本时询问是否更新",
            onClick = { viewModel.onToggleAutoCheck(!autoCheck) },
            leading = { IconWell(Icons.Outlined.Update) },
            trailing = { FlatSwitch(checked = autoCheck, onCheckedChange = viewModel::onToggleAutoCheck) },
        )
        RowGroupDivider()
        val busy = state is UpdateState.Checking || state is UpdateState.Downloading
        NavRow(
            title = checkRowTitle(state),
            supporting = checkRowSupporting(state, lastCheck),
            onClick = viewModel::onCheck.takeUnless { busy },
            leading = { IconWell(Icons.Outlined.SystemUpdate) },
            trailing = if (state is UpdateState.Checking) {
                { CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp) }
            } else {
                null
            },
        )
    }
}

private fun checkRowTitle(state: UpdateState): String {
    val version = state.candidateOrNull()?.version ?: return "检查新版本"
    return when (state) {
        is UpdateState.Downloading -> "正在下载 $version"
        is UpdateState.NeedsPermission, is UpdateState.Installing -> "正在更新到 $version"
        else -> "更新到 $version"
    }
}

private fun checkRowSupporting(state: UpdateState, lastCheck: Pair<Long, String>?): String = when (state) {
    UpdateState.Checking -> "正在检查…"
    is UpdateState.Failed -> state.message
    else -> lastCheck?.let { (at, result) -> "$result · ${formatCheckTime(at)}" } ?: "还没有检查过"
}

private val CHECK_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("M 月 d 日 HH:mm")

private fun formatCheckTime(epochMillis: Long): String =
    CHECK_TIME.format(Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()))
