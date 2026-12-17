package com.acgcompass.feature.discover

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 从别的页面打开「发现」并直接切到某个分区（例如新手任务里的「为你推荐」）。发现页读到后清掉。 */
object DiscoverTabRequest {
    private val pending = MutableStateFlow<DiscoverTab?>(null)
    val requested: StateFlow<DiscoverTab?> = pending.asStateFlow()

    fun request(tab: DiscoverTab) {
        pending.value = tab
    }

    fun consume(tab: DiscoverTab) {
        pending.compareAndSet(tab, null)
    }
}
