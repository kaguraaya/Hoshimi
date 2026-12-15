package com.acgcompass.data.onboarding

import com.acgcompass.data.credential.CredentialStore
import com.acgcompass.data.credential.SourceId
import com.acgcompass.data.datastore.SettingsDataStore
import com.acgcompass.data.local.dao.UserCollectionDao
import com.acgcompass.domain.onboarding.FirstRunStep
import com.acgcompass.domain.onboarding.FirstRunTasks
import com.acgcompass.domain.onboarding.firstRunTasksOf
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** 新手任务：打过分的动画部数、打开过的页面、是否填了 AI Key，以及卡片的显示方式。 */
@Singleton
class FirstRunTasksRepository @Inject constructor(
    private val settings: SettingsDataStore,
    private val collections: UserCollectionDao,
    private val credentials: CredentialStore,
) {
    val tasks: Flow<FirstRunTasks> = combine(
        settings.firstRunTasksMode,
        settings.firstRunTasksSeen,
        collections.observeRatedAnimeCount(),
        credentials.observeStatus().map { it[SourceId.AI_PROVIDER]?.configured == true }.distinctUntilChanged(),
        settings.firstRunTasksCollapsed,
    ) { mode, seen, rated, aiConfigured, collapsed ->
        firstRunTasksOf(mode, seen, rated, aiConfigured, collapsed)
    }.distinctUntilChanged()

    suspend fun markSeen(step: FirstRunStep) = settings.markFirstRunTaskSeen(step.key)

    /** 从「我的」重新打开：首页显示并展开。 */
    suspend fun show() {
        settings.setFirstRunTasksCollapsed(false)
        settings.setFirstRunTasksMode(FirstRunTasks.MODE_SHOWN)
    }

    suspend fun setCollapsed(collapsed: Boolean) = settings.setFirstRunTasksCollapsed(collapsed)

    suspend fun hide() = settings.setFirstRunTasksMode(FirstRunTasks.MODE_HIDDEN)
}
