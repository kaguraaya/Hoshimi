package com.acgcompass.feature.network

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.acgcompass.core.common.runCatchingCancellable
import com.acgcompass.core.network.NetworkActivityRecorder
import com.acgcompass.domain.connectivity.NetworkCapabilityChecker
import com.acgcompass.domain.connectivity.NetworkCheckResult
import com.acgcompass.domain.connectivity.NetworkCheckState
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 网络状况页：逐项检测（并行、各自出结果），并显示各项能力平时最近的成功 / 出错情况。 */
@HiltViewModel
class NetworkStatusViewModel @Inject constructor(
    private val checker: NetworkCapabilityChecker,
    recorder: NetworkActivityRecorder,
) : ViewModel() {
    private val mutableState = MutableStateFlow(NetworkStatusUiState())
    val state: StateFlow<NetworkStatusUiState> = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            val items = runCatchingCancellable { checker.items() }.getOrDefault(emptyList())
            mutableState.update { it.copy(items = items) }
        }
        viewModelScope.launch {
            recorder.status.collect { recent -> mutableState.update { it.copy(recent = recent) } }
        }
    }

    fun runChecks() {
        if (mutableState.value.running) return
        viewModelScope.launch {
            val items = runCatchingCancellable { checker.items() }.getOrDefault(mutableState.value.items)
            mutableState.update { current ->
                current.copy(
                    items = items,
                    running = true,
                    results = items.associateWith { NetworkCheckResult(it, NetworkCheckState.RUNNING, "正在检测…") },
                )
            }
            items.map { item ->
                async {
                    val result = runCatchingCancellable { checker.check(item) }
                        .getOrElse { NetworkCheckResult(item, NetworkCheckState.FAILED, "检测出错") }
                    mutableState.update { it.copy(results = it.results + (item to result)) }
                }
            }.awaitAll()
            mutableState.update { it.copy(running = false, lastCheckedAt = System.currentTimeMillis()) }
        }
    }
}
