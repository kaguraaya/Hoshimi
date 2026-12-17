package com.acgcompass.app.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.hilt.navigation.compose.hiltViewModel
import com.acgcompass.data.credential.SourceId
import com.acgcompass.domain.onboarding.FirstRunDestination
import com.acgcompass.domain.onboarding.FirstRunStep
import com.acgcompass.feature.home.FirstRunTasksViewModel
import com.acgcompass.feature.settings.DATA_SOURCE_KEY

/** 新手任务每一步点进去的页面。 */
internal fun firstRunRoute(destination: FirstRunDestination): String = when (destination) {
    FirstRunDestination.QUICK_RATE -> AppDestination.QuickRate.route
    FirstRunDestination.TASTE_PROFILE -> AppDestination.TasteProfile.route
    FirstRunDestination.AI_SETTINGS -> settingsSourceRoute(SourceId.AI_PROVIDER.name)
    FirstRunDestination.DISCOVER_RANKING -> AppDestination.Discover.route
    FirstRunDestination.BACKUP -> settingsSourceRoute(DATA_SOURCE_KEY)
}

/** 打开某个页面时记一笔，首页新手任务里对应的一步就算完成。 */
@Composable
internal fun MarkFirstRunSeen(step: FirstRunStep) {
    val tasks: FirstRunTasksViewModel = hiltViewModel()
    LaunchedEffect(step) { tasks.markSeen(step) }
}
