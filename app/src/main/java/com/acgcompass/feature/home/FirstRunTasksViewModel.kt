package com.acgcompass.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.acgcompass.core.common.runCatchingCancellable
import com.acgcompass.data.onboarding.FirstRunTasksRepository
import com.acgcompass.domain.onboarding.FirstRunStep
import com.acgcompass.domain.onboarding.FirstRunTasks
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** 首页新手任务卡；各页面打开时也用它记一笔「看过了」。 */
@HiltViewModel
class FirstRunTasksViewModel @Inject constructor(
    private val repository: FirstRunTasksRepository,
) : ViewModel() {
    val tasks: StateFlow<FirstRunTasks?> = repository.tasks
        .catch { emit(FirstRunTasks(visible = false, ratedAnime = 0, aiConfigured = false, done = emptySet())) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    fun markSeen(step: FirstRunStep) {
        viewModelScope.launch { runCatchingCancellable { repository.markSeen(step) } }
    }

    fun show() {
        viewModelScope.launch { runCatchingCancellable { repository.show() } }
    }

    fun setCollapsed(collapsed: Boolean) {
        viewModelScope.launch { runCatchingCancellable { repository.setCollapsed(collapsed) } }
    }

    fun hide() {
        viewModelScope.launch { runCatchingCancellable { repository.hide() } }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
