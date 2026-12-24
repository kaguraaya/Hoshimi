package com.acgcompass.feature.diagnostics

import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.acgcompass.BuildConfig
import com.acgcompass.core.common.CrashLog
import com.acgcompass.core.common.runCatchingCancellable
import com.acgcompass.core.network.BangumiLoginCheck
import com.acgcompass.core.network.NetworkActivityRecorder
import com.acgcompass.data.taste.TasteEngine
import com.acgcompass.data.taste.TasteSnapshotStore
import com.acgcompass.domain.repository.BackgroundTaskRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 诊断信息页的状态：[text] 是按勾选生成的全文（预览、复制、分享的都是它）。 */
data class DiagnosticsUiState(
    val sections: Set<DiagnosticsSection> = DiagnosticsSection.entries.toSet(),
    val text: String? = null,
)

/** 设置 → 数据安全 → 导出诊断信息：收集摘要、按勾选生成文本。 */
@HiltViewModel
class DiagnosticsViewModel @Inject constructor(
    private val tasks: BackgroundTaskRepository,
    private val network: NetworkActivityRecorder,
    private val tasteEngine: TasteEngine,
    private val snapshots: TasteSnapshotStore,
    private val loginCheck: BangumiLoginCheck,
) : ViewModel() {
    private val mutableState = MutableStateFlow(DiagnosticsUiState())
    val state: StateFlow<DiagnosticsUiState> = mutableState.asStateFlow()

    private var input: DiagnosticsInput? = null

    init {
        viewModelScope.launch {
            input = withContext(Dispatchers.IO) { collect() }
            render()
        }
    }

    fun onToggle(section: DiagnosticsSection) {
        mutableState.update {
            it.copy(sections = if (section in it.sections) it.sections - section else it.sections + section)
        }
        render()
    }

    private fun render() {
        val current = input ?: return
        mutableState.update { it.copy(text = DiagnosticsReport.render(current, it.sections)) }
    }

    private suspend fun collect(): DiagnosticsInput = DiagnosticsInput(
        createdAt = System.currentTimeMillis(),
        device = DeviceInfo(
            versionName = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            buildType = BuildConfig.BUILD_TYPE,
            android = Build.VERSION.RELEASE.orEmpty(),
            sdk = Build.VERSION.SDK_INT,
            device = "${Build.MANUFACTURER} ${Build.MODEL}",
            abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty(),
            language = Locale.getDefault().toLanguageTag(),
        ),
        network = network.status.value,
        tasks = runCatchingCancellable { tasks.observeStatuses().first() }.getOrDefault(emptyList()),
        stops = runCatchingCancellable { tasks.observeRecentStops().first() }.getOrDefault(emptyList()),
        crashes = CrashLog.entries(),
        taste = tasteStats(tasteEngine, snapshots),
        loginCheck = loginCheck.last?.label,
    )
}
