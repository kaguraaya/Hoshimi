package com.acgcompass.feature.home

import com.acgcompass.domain.onboarding.FirstRunDestination
import com.acgcompass.domain.onboarding.FirstRunTasks

/** 新手任务卡上的操作：点进某一步、折叠 / 展开、不再显示。 */
data class FirstRunCardActions(
    val onOpen: (FirstRunDestination) -> Unit = {},
    val onCollapsedChange: (Boolean) -> Unit = {},
    val onHide: () -> Unit = {},
)

/** 首页新手任务卡要显示的内容和操作。 */
data class FirstRunCardModel(val tasks: FirstRunTasks, val actions: FirstRunCardActions)
