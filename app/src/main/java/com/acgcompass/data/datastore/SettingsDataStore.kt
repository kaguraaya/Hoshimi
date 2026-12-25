package com.acgcompass.data.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import com.acgcompass.domain.cache.CacheLimitMode
import com.acgcompass.domain.cache.CachePolicy
import com.acgcompass.domain.model.ThemePreset
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * 单例 Preferences DataStore 委托。
 *
 * 使用 top-level [preferencesDataStore] 委托保证整个进程仅创建一个 DataStore 实例，
 * 避免多实例并发写入冲突（Jetpack DataStore 要求一个文件仅有一个实例）。
 */
private const val SETTINGS_DATASTORE_NAME = "acg_compass_settings"

/** 搜索历史最多保留条数；最新记录在前，超出后截断。 */
private const val MAX_SEARCH_HISTORY = 10

internal val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = SETTINGS_DATASTORE_NAME,
)

/**
 * 非敏感设置和开关的本地持久化层。
 *
 * 基于 Jetpack DataStore (Preferences) 保存布尔开关与主题等本地偏好，并以 [Flow] 对外暴露，
 * 提供 `suspend` setter 写入。**绝不**保存任何凭据 / key / token —— 凭据由
 * `CredentialStore`（Android Keystore 加密）单独加密隔离。
 *
 * 读取失败（如反序列化异常）时回退为 [SettingsState] 默认值，保证应用不崩溃。
 */
@Singleton
class SettingsDataStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val dataStore: DataStore<Preferences> = context.dataStore

    /** One-shot notice emitted when an authenticated Bangumi request confirms token invalidation. */
    val bangumiAuthNotice: Flow<String?> = dataStore.data.map { it[SettingsKeys.BANGUMI_AUTH_NOTICE] }

    val bangumiOAuthRefreshGate: Flow<BangumiOAuthRefreshGate> = dataStore.data.map {
        BangumiOAuthRefreshGate(
            attemptedExpiresAt = it[SettingsKeys.OAUTH_REFRESH_ATTEMPTED_EXPIRES_AT],
            retryAt = it[SettingsKeys.OAUTH_REFRESH_RETRY_AT] ?: 0L,
            failureCount = it[SettingsKeys.OAUTH_REFRESH_FAILURE_COUNT] ?: 0,
        )
    }

    suspend fun setBangumiAuthNotice(message: String) {
        dataStore.edit { it[SettingsKeys.BANGUMI_AUTH_NOTICE] = message }
    }

    suspend fun clearBangumiAuthNotice() {
        dataStore.edit { it.remove(SettingsKeys.BANGUMI_AUTH_NOTICE) }
    }

    suspend fun recordOAuthRefreshFailure(expiresAt: Long?, retryAt: Long, failureCount: Int) {
        dataStore.edit {
            expiresAt?.let { value -> it[SettingsKeys.OAUTH_REFRESH_ATTEMPTED_EXPIRES_AT] = value }
            it[SettingsKeys.OAUTH_REFRESH_RETRY_AT] = retryAt
            it[SettingsKeys.OAUTH_REFRESH_FAILURE_COUNT] = failureCount
        }
    }

    suspend fun clearOAuthRefreshGate() {
        dataStore.edit {
            it.remove(SettingsKeys.OAUTH_REFRESH_ATTEMPTED_EXPIRES_AT)
            it.remove(SettingsKeys.OAUTH_REFRESH_RETRY_AT)
            it.remove(SettingsKeys.OAUTH_REFRESH_FAILURE_COUNT)
        }
    }

    /** 聚合所有非敏感开关的设置快照流。任一字段变更都会发射新的 [SettingsState]。 */
    val settings: Flow<SettingsState> = dataStore.data.map { prefs -> prefs.toSettingsState() }

    /** Atomically restore non-sensitive settings from a backup; credentials stay in CredentialStore. */
    suspend fun replaceSettings(state: SettingsState) {
        dataStore.edit { prefs ->
            prefs[SettingsKeys.ALLOW_AI_ANALYZE_REVIEWS] = state.allowAiAnalyzeReviews
            prefs[SettingsKeys.RECORD_TIME_MACHINE_SNAPSHOTS] = state.recordTimeMachineSnapshots
            prefs[SettingsKeys.BANGUMI_ENABLED] = state.bangumiEnabled
            prefs[SettingsKeys.ANILIST_ENABLED] = state.anilistEnabled
            prefs[SettingsKeys.JIKAN_ENABLED] = state.jikanEnabled
            prefs[SettingsKeys.MAL_ENABLED] = state.malEnabled
            prefs[SettingsKeys.VNDB_ENABLED] = state.vndbEnabled
            prefs[SettingsKeys.SHOW_ADULT_CONTENT] = state.showAdultContent
            prefs[SettingsKeys.AUTO_TRANSLATE_VNDB_DESCRIPTION] = state.autoTranslateVndbDescription
            prefs[SettingsKeys.ONBOARDING_SHOWN] = state.onboardingShown
            prefs[SettingsKeys.THEME_MODE] = state.themeMode.toStorage()
            prefs[SettingsKeys.DYNAMIC_COLOR] = state.dynamicColor
            prefs[SettingsKeys.LIGHT_THEME_PRESET] = state.lightThemePreset.name
            prefs[SettingsKeys.DARK_THEME_PRESET] = state.darkThemePreset.name
            prefs[SettingsKeys.PREDICTIVE_BACK_ENABLED] = state.predictiveBackEnabled
            prefs[SettingsKeys.AI_THINKING_ENABLED_PROVIDERS] = state.aiThinkingEnabledProviders
            prefs[SettingsKeys.AI_TAG_CLASSIFICATION_MAX] = state.aiTagClassificationMax
            prefs[SettingsKeys.BANGUMI_API_BASE_URL] = normalizeBaseUrl(state.bangumiApiBaseUrl)
            prefs[SettingsKeys.BANGUMI_NONOFFICIAL_TOKEN_CONSENT] = state.bangumiNonOfficialTokenConsent
            prefs[SettingsKeys.AUTO_SYNC_INTERVAL_MINUTES] = state.autoSyncIntervalMinutes
            prefs[SettingsKeys.RECOMMEND_MIN_COMMUNITY_SCORE] = state.recommendMinCommunityScore
            prefs[SettingsKeys.TASTE_MATCH_THRESHOLD] = state.tasteMatchThreshold
            prefs[SettingsKeys.AUTO_CACHE_MAX_COUNT] = state.autoCacheMaxCount
            prefs[SettingsKeys.CACHE_LIMIT_MODE] = state.cacheLimitMode.name
            prefs[SettingsKeys.CACHE_SPACE_LIMIT_MB] = state.cacheSpaceLimitMb
            prefs[SettingsKeys.CACHE_BACKGROUND_FILL_ENABLED] = state.cacheBackgroundFillEnabled
        }
    }

    /** Reset preferences to their defaults when the user explicitly resets local data. */
    suspend fun clearAll() {
        dataStore.edit { it.clear() }
    }

    /** 是否允许把短评发给 AI。 */
    val allowAiAnalyzeReviews: Flow<Boolean> =
        dataStore.data.map {
            it[SettingsKeys.ALLOW_AI_ANALYZE_REVIEWS] ?: SettingsState.DEFAULT_ALLOW_AI_ANALYZE_REVIEWS
        }

    /** 加入待补池时是否同步为 Bangumi「想看」。 */
    val syncBacklogToBangumi: Flow<Boolean> = dataStore.data.map { it[SettingsKeys.SYNC_BACKLOG_TO_BANGUMI] ?: true }

    /** 口味匹配度分支（[com.acgcompass.domain.taste.TasteMatchBranch.key]）：常规 / 保守 / 激进。 */
    val tasteMatchBranch: Flow<String> =
        dataStore.data.map { it[SettingsKeys.TASTE_MATCH_BRANCH] ?: DEFAULT_MATCH_BRANCH }

    suspend fun setTasteMatchBranch(key: String) {
        dataStore.edit { it[SettingsKeys.TASTE_MATCH_BRANCH] = key }
    }

    suspend fun setSyncBacklogToBangumi(enabled: Boolean) {
        dataStore.edit { it[SettingsKeys.SYNC_BACKLOG_TO_BANGUMI] = enabled }
    }

    /** 等待同步成 Bangumi「想看」的作品 id。 */
    val pendingWishWorkIds: Flow<Set<String>> = dataStore.data.map { it[SettingsKeys.PENDING_WISH_WORK_IDS].orEmpty() }

    suspend fun updatePendingWish(transform: (Set<String>) -> Set<String>) {
        dataStore.edit { prefs ->
            prefs[SettingsKeys.PENDING_WISH_WORK_IDS] = transform(prefs[SettingsKeys.PENDING_WISH_WORK_IDS].orEmpty())
        }
    }

    /** 已有的待补池是否已经补同步过一次。 */
    val wishBackfillDone: Flow<Boolean> = dataStore.data.map { it[SettingsKeys.WISH_BACKFILL_DONE] ?: false }

    suspend fun setWishBackfillDone() {
        dataStore.edit { it[SettingsKeys.WISH_BACKFILL_DONE] = true }
    }

    /** 评分差异页：进入时是否自动去其它平台补评分。 */
    val scoreDiffAutoBackfill: Flow<Boolean> = dataStore.data.map { it[SettingsKeys.SCORE_DIFF_AUTO_BACKFILL] ?: true }

    /**
     * 旧版本记录的后台补评分「最近查过」（作品 id → 查询时间）。现在记录在数据库里，
     * 只在第一次运行时读出来搬过去，然后 [clearRatingBackfillAttempts]。
     */
    val ratingBackfillAttempts: Flow<Map<String, Long>> = dataStore.data.map { prefs ->
        prefs[SettingsKeys.RATING_BACKFILL_ATTEMPTS].orEmpty().mapNotNull { entry ->
            val at = entry.substringAfterLast('@').toLongOrNull()
            at?.let { entry.substringBeforeLast('@') to it }
        }.toMap()
    }

    suspend fun clearRatingBackfillAttempts() {
        dataStore.edit { prefs -> prefs.remove(SettingsKeys.RATING_BACKFILL_ATTEMPTS) }
    }

    /** 是否记录本地时光机快照。 */
    val recordTimeMachineSnapshots: Flow<Boolean> = dataStore.data.map {
        it[SettingsKeys.RECORD_TIME_MACHINE_SNAPSHOTS] ?: SettingsState.DEFAULT_RECORD_TIME_MACHINE_SNAPSHOTS
    }

    /** Bangumi 数据源启用开关。 */
    val bangumiEnabled: Flow<Boolean> =
        dataStore.data.map { it[SettingsKeys.BANGUMI_ENABLED] ?: SettingsState.DEFAULT_BANGUMI_ENABLED }

    /** AniList 数据源启用开关。 */
    val anilistEnabled: Flow<Boolean> =
        dataStore.data.map { it[SettingsKeys.ANILIST_ENABLED] ?: SettingsState.DEFAULT_ANILIST_ENABLED }

    /** Jikan 数据源启用开关。 */
    val jikanEnabled: Flow<Boolean> =
        dataStore.data.map { it[SettingsKeys.JIKAN_ENABLED] ?: SettingsState.DEFAULT_JIKAN_ENABLED }

    /** MAL 官方数据源启用开关。 */
    val malEnabled: Flow<Boolean> =
        dataStore.data.map { it[SettingsKeys.MAL_ENABLED] ?: SettingsState.DEFAULT_MAL_ENABLED }

    /** VNDB 数据源启用开关。 */
    val vndbEnabled: Flow<Boolean> =
        dataStore.data.map { it[SettingsKeys.VNDB_ENABLED] ?: SettingsState.DEFAULT_VNDB_ENABLED }

    /** 是否显示 VNDB 成人内容（分级过滤）。 */
    val showAdultContent: Flow<Boolean> =
        dataStore.data.map { it[SettingsKeys.SHOW_ADULT_CONTENT] ?: SettingsState.DEFAULT_SHOW_ADULT_CONTENT }

    val autoTranslateVndbDescription: Flow<Boolean> =
        dataStore.data.map {
            it[SettingsKeys.AUTO_TRANSLATE_VNDB_DESCRIPTION]
                ?: SettingsState.DEFAULT_AUTO_TRANSLATE_VNDB_DESCRIPTION
        }

    /** 首启引导是否已展示。 */
    val onboardingShown: Flow<Boolean> =
        dataStore.data.map { it[SettingsKeys.ONBOARDING_SHOWN] ?: SettingsState.DEFAULT_ONBOARDING_SHOWN }

    /** 主题模式（system/light/dark）。 */
    val themeMode: Flow<ThemeMode> =
        dataStore.data.map { ThemeMode.fromStorage(it[SettingsKeys.THEME_MODE]) }

    /** 是否启用动态取色（Material You）。 */
    val dynamicColor: Flow<Boolean> =
        dataStore.data.map { it[SettingsKeys.DYNAMIC_COLOR] ?: SettingsState.DEFAULT_DYNAMIC_COLOR }

    val lightThemePreset: Flow<ThemePreset> =
        dataStore.data.map { ThemePreset.fromStorage(it[SettingsKeys.LIGHT_THEME_PRESET]) }

    val darkThemePreset: Flow<ThemePreset> =
        dataStore.data.map { ThemePreset.fromStorage(it[SettingsKeys.DARK_THEME_PRESET]) }

    val predictiveBackEnabled: Flow<Boolean> =
        dataStore.data.map {
            it[SettingsKeys.PREDICTIVE_BACK_ENABLED] ?: SettingsState.DEFAULT_PREDICTIVE_BACK_ENABLED
        }

    /** Bangumi API Base URL。 */
    val bangumiApiBaseUrl: Flow<String> =
        dataStore.data.map { it[SettingsKeys.BANGUMI_API_BASE_URL] ?: SettingsState.DEFAULT_BANGUMI_API_BASE_URL }

    /**
     * 用户选择的 AI provider 形态标识，使用 [com.acgcompass.data.remote.ai.ProviderId] 枚举名。
     * 仅持久化「选哪个 provider 形态」这一**非敏感**选择，凭据仍由 `CredentialStore` 加密隔离。
     * 未设置时为空字符串（由选择器回退到按 baseUrl 推断或 OpenAI 形态）。
     */
    val aiProviderId: Flow<String> =
        dataStore.data.map { it[SettingsKeys.AI_PROVIDER_ID] ?: "" }

    val aiThinkingEnabledProviders: Flow<Set<String>> =
        dataStore.data.map { it[SettingsKeys.AI_THINKING_ENABLED_PROVIDERS] ?: emptySet() }

    suspend fun setAiThinkingEnabled(providerId: String, enabled: Boolean) {
        dataStore.edit { prefs ->
            val current = prefs[SettingsKeys.AI_THINKING_ENABLED_PROVIDERS].orEmpty()
            prefs[SettingsKeys.AI_THINKING_ENABLED_PROVIDERS] =
                if (enabled) current + providerId else current - providerId
        }
    }

    val aiTagClassificationMax: Flow<Int> = dataStore.data.map {
        (it[SettingsKeys.AI_TAG_CLASSIFICATION_MAX] ?: SettingsState.DEFAULT_AI_TAG_CLASSIFICATION_MAX)
            .coerceIn(
                SettingsState.MIN_AI_TAG_CLASSIFICATION_MAX,
                SettingsState.MAX_AI_TAG_CLASSIFICATION_MAX,
            )
    }

    suspend fun setAiTagClassificationMax(value: Int) {
        dataStore.edit {
            it[SettingsKeys.AI_TAG_CLASSIFICATION_MAX] = value.coerceIn(
                SettingsState.MIN_AI_TAG_CLASSIFICATION_MAX,
                SettingsState.MAX_AI_TAG_CLASSIFICATION_MAX,
            )
        }
    }

    val tasteProfileInputFingerprint: Flow<String?> =
        dataStore.data.map { it[SettingsKeys.TASTE_PROFILE_INPUT_FINGERPRINT] }

    suspend fun setTasteProfileInputFingerprint(value: String) {
        dataStore.edit { it[SettingsKeys.TASTE_PROFILE_INPUT_FINGERPRINT] = value }
    }

    /** 持久化用户选择的 AI provider 形态标识。 */
    suspend fun setAiProviderId(providerId: String) {
        dataStore.edit { it[SettingsKeys.AI_PROVIDER_ID] = providerId }
    }

    /** 首页展示模块偏好（启用的模块 key 集合）。空集合表示「全部默认显示」。 */
    val homeModules: Flow<Set<String>> =
        dataStore.data.map { it[SettingsKeys.HOME_MODULES] ?: HomeModulePrefs.DEFAULT_KEYS }

    /** 自动同步间隔（分钟）。0 = 关闭。 */
    val autoSyncIntervalMinutes: Flow<Int> =
        dataStore.data.map {
            it[SettingsKeys.AUTO_SYNC_INTERVAL_MINUTES] ?: SettingsState.DEFAULT_AUTO_SYNC_INTERVAL_MINUTES
        }

    /** 设置自动同步间隔（分钟）。负数钳为 0（关闭）。 */
    suspend fun setAutoSyncIntervalMinutes(minutes: Int) {
        dataStore.edit { it[SettingsKeys.AUTO_SYNC_INTERVAL_MINUTES] = minutes.coerceAtLeast(0) }
    }

    /** 推荐过滤的社区均分下限（0~10，0=不限）。 */
    val recommendMinCommunityScore: Flow<Float> =
        dataStore.data.map {
            it[SettingsKeys.RECOMMEND_MIN_COMMUNITY_SCORE]
                ?: SettingsState.DEFAULT_RECOMMEND_MIN_COMMUNITY_SCORE
        }

    /** 设置推荐社区均分下限，并限制到 0~10。 */
    suspend fun setRecommendMinCommunityScore(score: Float) {
        dataStore.edit { it[SettingsKeys.RECOMMEND_MIN_COMMUNITY_SCORE] = score.coerceIn(0f, 10f) }
    }

    /** 口味匹配度阈值（0~1，0=关闭该过滤）。 */
    val tasteMatchThreshold: Flow<Float> =
        dataStore.data.map { it[SettingsKeys.TASTE_MATCH_THRESHOLD] ?: SettingsState.DEFAULT_TASTE_MATCH_THRESHOLD }

    /** 设置口味匹配度阈值，并限制到 0~1。 */
    suspend fun setTasteMatchThreshold(threshold: Float) {
        dataStore.edit { it[SettingsKeys.TASTE_MATCH_THRESHOLD] = threshold.coerceIn(0f, 1f) }
    }

    /** 待补池展示形态偏好：true 为网格，false 为列表；默认使用网格。 */
    val backlogGridMode: Flow<Boolean> =
        dataStore.data.map { it[SettingsKeys.BACKLOG_GRID_MODE] ?: true }

    /** 持久化待补池网格/列表展示形态。 */
    suspend fun setBacklogGridMode(grid: Boolean) {
        dataStore.edit { it[SettingsKeys.BACKLOG_GRID_MODE] = grid }
    }

    /** 推荐偏好（设置 → 推荐偏好）；没设过时是默认偏好，排序和没有这项设置时一样。 */
    val recommendPreferences: Flow<com.acgcompass.domain.recommend.RecommendPreferences> =
        dataStore.data.map {
            com.acgcompass.domain.recommend.RecommendPreferences.decode(it[SettingsKeys.RECOMMEND_PREFERENCES])
        }

    suspend fun setRecommendPreferences(prefs: com.acgcompass.domain.recommend.RecommendPreferences) {
        dataStore.edit { it[SettingsKeys.RECOMMEND_PREFERENCES] = prefs.normalized().encode() }
    }

    /** 是否记录并显示发现页的最近搜索。 */
    val searchHistoryEnabled: Flow<Boolean> = dataStore.data.map { it[SettingsKeys.SEARCH_HISTORY_ENABLED] ?: true }

    suspend fun setSearchHistoryEnabled(enabled: Boolean) {
        dataStore.edit { it[SettingsKeys.SEARCH_HISTORY_ENABLED] = enabled }
    }

    /** 打开应用时检查新版本（默认开）。 */
    val appUpdateAutoCheck: Flow<Boolean> = dataStore.data.map { it[SettingsKeys.APP_UPDATE_AUTO_CHECK] ?: true }

    suspend fun setAppUpdateAutoCheck(enabled: Boolean) {
        dataStore.edit { it[SettingsKeys.APP_UPDATE_AUTO_CHECK] = enabled }
    }

    /** 用户选了「跳过这个版本」的发布标签；出了更新的版本才再提示。 */
    val appUpdateSkippedTag: Flow<String?> = dataStore.data.map { it[SettingsKeys.APP_UPDATE_SKIPPED_TAG] }

    suspend fun setAppUpdateSkippedTag(tag: String) {
        dataStore.edit { it[SettingsKeys.APP_UPDATE_SKIPPED_TAG] = tag }
    }

    /** 上次检查新版本的时间（毫秒）和一句话结果。 */
    val appUpdateLastCheck: Flow<Pair<Long, String>?> = dataStore.data.map { prefs ->
        val at = prefs[SettingsKeys.APP_UPDATE_LAST_CHECK_AT] ?: return@map null
        at to prefs[SettingsKeys.APP_UPDATE_LAST_RESULT].orEmpty()
    }

    suspend fun setAppUpdateLastCheck(at: Long, result: String) {
        dataStore.edit {
            it[SettingsKeys.APP_UPDATE_LAST_CHECK_AT] = at
            it[SettingsKeys.APP_UPDATE_LAST_RESULT] = result
        }
    }

    /** 「补充作品库」已经按 Bangumi 排行补到第几名（下次从这里接着往后补）。 */
    val localPoolExpandOffset: Flow<Int> = dataStore.data.map { it[SettingsKeys.LOCAL_POOL_EXPAND_OFFSET] ?: 0 }

    suspend fun setLocalPoolExpandOffset(offset: Int) {
        dataStore.edit { it[SettingsKeys.LOCAL_POOL_EXPAND_OFFSET] = offset }
    }

    /** 首页新手任务卡的显示方式：`auto`（新用户自动显示）、`shown`（手动打开）、`hidden`（不再显示）。 */
    val firstRunTasksMode: Flow<String> = dataStore.data.map { it[SettingsKeys.FIRST_RUN_TASKS_MODE] ?: "auto" }

    suspend fun setFirstRunTasksMode(mode: String) {
        dataStore.edit { it[SettingsKeys.FIRST_RUN_TASKS_MODE] = mode }
    }

    /** 首页新手任务卡是否折叠成一行。 */
    val firstRunTasksCollapsed: Flow<Boolean> =
        dataStore.data.map { it[SettingsKeys.FIRST_RUN_TASKS_COLLAPSED] ?: false }

    suspend fun setFirstRunTasksCollapsed(collapsed: Boolean) {
        dataStore.edit { it[SettingsKeys.FIRST_RUN_TASKS_COLLAPSED] = collapsed }
    }

    /** 详情页「口味匹配度 / 预计评分」的依据是否展开；默认只显示大字和横条。 */
    val detailPredictionExpanded: Flow<Boolean> =
        dataStore.data.map { it[SettingsKeys.DETAIL_PREDICTION_EXPANDED] ?: false }

    suspend fun setDetailPredictionExpanded(expanded: Boolean) {
        dataStore.edit { it[SettingsKeys.DETAIL_PREDICTION_EXPANDED] = expanded }
    }

    /** 新手任务里已经打开过的页面（口味画像、推荐、备份）。 */
    val firstRunTasksSeen: Flow<Set<String>> = dataStore.data.map { it[SettingsKeys.FIRST_RUN_TASKS_SEEN].orEmpty() }

    suspend fun markFirstRunTaskSeen(step: String) {
        dataStore.edit { prefs ->
            prefs[SettingsKeys.FIRST_RUN_TASKS_SEEN] = prefs[SettingsKeys.FIRST_RUN_TASKS_SEEN].orEmpty() + step
        }
    }

    /** 口味排行页的作品库说明卡是否已被用户关掉。 */
    val tasteRankHintDismissed: Flow<Boolean> =
        dataStore.data.map { it[SettingsKeys.TASTE_RANK_HINT_DISMISSED] ?: false }

    suspend fun setTasteRankHintDismissed(dismissed: Boolean) {
        dataStore.edit { it[SettingsKeys.TASTE_RANK_HINT_DISMISSED] = dismissed }
    }

    /**
     * 番剧信息自动缓存目标上限（部数）。0 = 未设置（由 App 智能决定，用 [SettingsState.AUTO_CACHE_DEFAULT_TARGET]）。
     * 仅影响「公共发现池番剧信息」自动缓存规模，不影响封面等其他缓存。
     */
    val autoCacheMaxCount: Flow<Int> =
        dataStore.data.map {
            (it[SettingsKeys.AUTO_CACHE_MAX_COUNT] ?: SettingsState.DEFAULT_AUTO_CACHE_MAX_COUNT)
                .takeIf { value -> value > 0 } ?: CachePolicy.DEFAULT_COUNT_LIMIT
        }

    /** 设置番剧信息自动缓存目标上限（部数）；负数钳为 0（未设置=App 决定）。 */
    suspend fun setAutoCacheMaxCount(count: Int) {
        dataStore.edit {
            it[SettingsKeys.AUTO_CACHE_MAX_COUNT] =
                count.coerceIn(CachePolicy.MIN_COUNT_LIMIT, CachePolicy.MAX_COUNT_LIMIT)
        }
    }

    val cacheLimitMode: Flow<CacheLimitMode> =
        dataStore.data.map { prefs ->
            CacheLimitMode.entries.firstOrNull { it.name == prefs[SettingsKeys.CACHE_LIMIT_MODE] }
                ?: SettingsState.DEFAULT_CACHE_LIMIT_MODE
        }

    val cacheSpaceLimitMb: Flow<Int> = dataStore.data.map { prefs ->
        prefs[SettingsKeys.CACHE_SPACE_LIMIT_MB] ?: SettingsState.DEFAULT_CACHE_SPACE_LIMIT_MB
    }

    val cacheBackgroundFillEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[SettingsKeys.CACHE_BACKGROUND_FILL_ENABLED] ?: SettingsState.DEFAULT_CACHE_BACKGROUND_FILL_ENABLED
    }

    suspend fun setCacheLimitMode(mode: CacheLimitMode) {
        dataStore.edit { it[SettingsKeys.CACHE_LIMIT_MODE] = mode.name }
    }

    suspend fun setCacheSpaceLimitMb(megabytes: Int) {
        dataStore.edit { it[SettingsKeys.CACHE_SPACE_LIMIT_MB] = megabytes.coerceIn(50, 5_120) }
    }

    suspend fun setCacheBackgroundFillEnabled(enabled: Boolean) {
        dataStore.edit { it[SettingsKeys.CACHE_BACKGROUND_FILL_ENABLED] = enabled }
    }

    /** 最近搜索历史，以换行分隔持久化；读取时清理空项并限制条数。 */
    val searchHistory: Flow<List<String>> =
        dataStore.data.map { prefs -> prefs[SettingsKeys.SEARCH_HISTORY].toHistoryList() }

    /** 记录搜索关键词；去重后置顶并截断到上限，忽略空白值。 */
    suspend fun addSearchHistory(query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        dataStore.edit { prefs ->
            val current = prefs[SettingsKeys.SEARCH_HISTORY].toHistoryList()
            val next = (listOf(q) + current.filterNot { it.equals(q, ignoreCase = true) }).take(MAX_SEARCH_HISTORY)
            prefs[SettingsKeys.SEARCH_HISTORY] = next.joinToString("\n")
        }
    }

    /** 删除单条搜索历史。 */
    suspend fun removeSearchHistory(query: String) {
        dataStore.edit { prefs ->
            val next = prefs[SettingsKeys.SEARCH_HISTORY].toHistoryList().filterNot { it == query }
            if (next.isEmpty()) {
                prefs.remove(
                    SettingsKeys.SEARCH_HISTORY,
                )
            } else {
                prefs[SettingsKeys.SEARCH_HISTORY] = next.joinToString("\n")
            }
        }
    }

    /** 清空搜索历史。 */
    suspend fun clearSearchHistory() {
        dataStore.edit { it.remove(SettingsKeys.SEARCH_HISTORY) }
    }

    /** 当前 Bangumi 用户名（登录/同步后由 `/v0/me` 写入）；未登录为 `null`。 */
    val bangumiUsername: Flow<String?> =
        dataStore.data.map { it[SettingsKeys.BANGUMI_USERNAME]?.takeIf { n -> n.isNotBlank() } }

    /** 写入 Bangumi 用户名（登录成功 / 同步时）。空白忽略。 */
    suspend fun setBangumiUsername(name: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        dataStore.edit { it[SettingsKeys.BANGUMI_USERNAME] = n }
    }

    /** 清除 Bangumi 用户名（清除授权时）。 */
    suspend fun clearBangumiUsername() {
        dataStore.edit { it.remove(SettingsKeys.BANGUMI_USERNAME) }
    }

    /** 上次成功同步收藏时的 Bangumi 账号。退出登录不清除，用来发现「换了账号」。 */
    val lastSyncedBangumiUser: Flow<String?> =
        dataStore.data.map { it[SettingsKeys.LAST_SYNCED_BANGUMI_USER]?.takeIf { n -> n.isNotBlank() } }

    suspend fun setLastSyncedBangumiUser(name: String) {
        dataStore.edit { it[SettingsKeys.LAST_SYNCED_BANGUMI_USER] = name.trim() }
    }

    /** 等待用户选择的账号切换：旧账号 to 新账号；没有时为 null。 */
    val pendingAccountSwitch: Flow<Pair<String, String>?> = dataStore.data.map { prefs ->
        val from = prefs[SettingsKeys.ACCOUNT_SWITCH_FROM]
        val to = prefs[SettingsKeys.ACCOUNT_SWITCH_TO]
        if (from.isNullOrBlank() || to.isNullOrBlank()) null else from to to
    }

    suspend fun setPendingAccountSwitch(from: String, to: String) {
        dataStore.edit {
            it[SettingsKeys.ACCOUNT_SWITCH_FROM] = from
            it[SettingsKeys.ACCOUNT_SWITCH_TO] = to
        }
    }

    suspend fun clearPendingAccountSwitch() {
        dataStore.edit {
            it.remove(SettingsKeys.ACCOUNT_SWITCH_FROM)
            it.remove(SettingsKeys.ACCOUNT_SWITCH_TO)
        }
    }

    /** 最近浏览过的作品 id（最新在前，最多 12 条），供搜索页空态「最近浏览」展示。 */
    val recentlyViewedWorkIds: Flow<List<String>> =
        dataStore.data.map { prefs -> prefs[SettingsKeys.RECENTLY_VIEWED].toHistoryList() }

    /** 记录一次「点开作品」——去重置顶、截断到 12 条。 */
    suspend fun addRecentlyViewed(workId: String) {
        val id = workId.trim()
        if (id.isEmpty()) return
        dataStore.edit { prefs ->
            val next = (listOf(id) + prefs[SettingsKeys.RECENTLY_VIEWED].toHistoryList().filterNot { it == id }).take(
                12,
            )
            prefs[SettingsKeys.RECENTLY_VIEWED] = next.joinToString("\n")
        }
    }

    /** 将换行分隔的持久化字符串解析为清理后的历史列表。 */
    private fun String?.toHistoryList(): List<String> =
        this?.split('\n')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

    /** 设置启用的首页模块集合。 */
    suspend fun setHomeModules(keys: Set<String>) {
        dataStore.edit { it[SettingsKeys.HOME_MODULES] = keys }
    }

    /** 设置 Bangumi API Base URL；空白时回退官方地址，并补齐结尾斜杠。 */
    suspend fun setBangumiApiBaseUrl(url: String) {
        val normalized = normalizeBaseUrl(url)
        dataStore.edit { it[SettingsKeys.BANGUMI_API_BASE_URL] = normalized }
    }

    /** 设置是否已确认「非官方 API + 个人 Token」隐私风险。 */
    suspend fun setBangumiNonOfficialTokenConsent(consented: Boolean) {
        dataStore.edit { prefs ->
            prefs[SettingsKeys.BANGUMI_NONOFFICIAL_TOKEN_CONSENT] = consented
            // 重新同意转发时清掉「实测不转发」的记录，下次个人请求再测一次。
            if (consented) prefs.remove(SettingsKeys.BANGUMI_TOKEN_IGNORED_HOST)
        }
    }

    /** 记下实测不转发登录凭据的地址（只记最近一个）。 */
    suspend fun setBangumiTokenIgnoredHost(host: String) {
        dataStore.edit { it[SettingsKeys.BANGUMI_TOKEN_IGNORED_HOST] = host }
    }

    /** 一键登录是否经登录中转服务。 */
    val bangumiOAuthViaRelay: Flow<Boolean> =
        dataStore.data.map { it[SettingsKeys.BANGUMI_OAUTH_VIA_RELAY] ?: SettingsState.DEFAULT_BANGUMI_OAUTH_VIA_RELAY }

    suspend fun setBangumiOAuthViaRelay(enabled: Boolean) {
        dataStore.edit { it[SettingsKeys.BANGUMI_OAUTH_VIA_RELAY] = enabled }
    }

    /** 登录后的账号信息和收藏是否经登录中转服务同步。 */
    val bangumiSyncViaRelay: Flow<Boolean> =
        dataStore.data.map { it[SettingsKeys.BANGUMI_SYNC_VIA_RELAY] ?: SettingsState.DEFAULT_BANGUMI_SYNC_VIA_RELAY }

    suspend fun setBangumiSyncViaRelay(enabled: Boolean) {
        dataStore.edit { it[SettingsKeys.BANGUMI_SYNC_VIA_RELAY] = enabled }
    }

    /** 设置是否允许把短评发给 AI。 */
    suspend fun setAllowAiAnalyzeReviews(enabled: Boolean) {
        dataStore.edit { it[SettingsKeys.ALLOW_AI_ANALYZE_REVIEWS] = enabled }
    }

    suspend fun setScoreDiffAutoBackfill(enabled: Boolean) {
        dataStore.edit { it[SettingsKeys.SCORE_DIFF_AUTO_BACKFILL] = enabled }
    }

    /** 每周自动备份（默认开）。 */
    val autoBackupEnabled: Flow<Boolean> = dataStore.data.map { it[SettingsKeys.AUTO_BACKUP_ENABLED] ?: true }

    suspend fun setAutoBackupEnabled(enabled: Boolean) {
        dataStore.edit { it[SettingsKeys.AUTO_BACKUP_ENABLED] = enabled }
    }

    /** 自动备份最近一次的结果：成功时间（0 表示还没成功过）和最近一次失败的原因。 */
    val autoBackupStatus: Flow<Pair<Long, String?>> = dataStore.data.map {
        (it[SettingsKeys.AUTO_BACKUP_LAST_SUCCESS] ?: 0L) to it[SettingsKeys.AUTO_BACKUP_LAST_ERROR]
    }

    suspend fun recordAutoBackupSuccess(at: Long) {
        dataStore.edit {
            it[SettingsKeys.AUTO_BACKUP_LAST_SUCCESS] = at
            it.remove(SettingsKeys.AUTO_BACKUP_LAST_ERROR)
        }
    }

    suspend fun recordAutoBackupFailure(reason: String) {
        dataStore.edit { it[SettingsKeys.AUTO_BACKUP_LAST_ERROR] = reason }
    }

    /** 首页「今日补番签」是否用 AI 生成。 */
    val aiDailyDraw: Flow<Boolean> = dataStore.data.map { it[SettingsKeys.AI_DAILY_DRAW] ?: false }

    suspend fun setAiDailyDraw(enabled: Boolean) {
        dataStore.edit { it[SettingsKeys.AI_DAILY_DRAW] = enabled }
    }

    /** 设置是否记录本地时光机快照。 */
    suspend fun setRecordTimeMachineSnapshots(enabled: Boolean) {
        dataStore.edit { it[SettingsKeys.RECORD_TIME_MACHINE_SNAPSHOTS] = enabled }
    }

    /** 设置 Bangumi 数据源启用状态。 */
    suspend fun setBangumiEnabled(enabled: Boolean) {
        dataStore.edit { it[SettingsKeys.BANGUMI_ENABLED] = enabled }
    }

    /** 设置 AniList 数据源启用状态。 */
    suspend fun setAnilistEnabled(enabled: Boolean) {
        dataStore.edit { it[SettingsKeys.ANILIST_ENABLED] = enabled }
    }

    /** 设置 Jikan 数据源启用状态。 */
    suspend fun setJikanEnabled(enabled: Boolean) {
        dataStore.edit { it[SettingsKeys.JIKAN_ENABLED] = enabled }
    }

    /** 设置 MAL 官方数据源启用状态。 */
    suspend fun setMalEnabled(enabled: Boolean) {
        dataStore.edit { it[SettingsKeys.MAL_ENABLED] = enabled }
    }

    /** 设置 VNDB 数据源启用状态。 */
    suspend fun setVndbEnabled(enabled: Boolean) {
        dataStore.edit { it[SettingsKeys.VNDB_ENABLED] = enabled }
    }

    /** 设置是否显示 VNDB 成人内容。 */
    suspend fun setShowAdultContent(enabled: Boolean) {
        dataStore.edit { it[SettingsKeys.SHOW_ADULT_CONTENT] = enabled }
    }

    suspend fun setAutoTranslateVndbDescription(enabled: Boolean) {
        dataStore.edit { it[SettingsKeys.AUTO_TRANSLATE_VNDB_DESCRIPTION] = enabled }
    }

    /** 设置首启引导是否已展示。 */
    suspend fun setOnboardingShown(shown: Boolean) {
        dataStore.edit { it[SettingsKeys.ONBOARDING_SHOWN] = shown }
    }

    /** 设置主题模式。 */
    suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit { it[SettingsKeys.THEME_MODE] = mode.toStorage() }
    }

    /** 设置是否启用动态取色。 */
    suspend fun setDynamicColor(enabled: Boolean) {
        dataStore.edit { it[SettingsKeys.DYNAMIC_COLOR] = enabled }
    }

    suspend fun setLightThemePreset(preset: ThemePreset) {
        dataStore.edit { it[SettingsKeys.LIGHT_THEME_PRESET] = preset.name }
    }

    suspend fun setDarkThemePreset(preset: ThemePreset) {
        dataStore.edit { it[SettingsKeys.DARK_THEME_PRESET] = preset.name }
    }

    suspend fun setPredictiveBackEnabled(enabled: Boolean) {
        dataStore.edit { it[SettingsKeys.PREDICTIVE_BACK_ENABLED] = enabled }
    }

    // 榜单结果缓存位于 Room `ranking_cache` 表（见 RankingCacheDao），
    // 不再使用 Preferences；此处原 getRankingOrder/saveRankingOrder 已移除。

    /** 归一化 Base URL：去除空白、空值回退官方地址并补齐结尾斜杠；可达性由连接测试负责。 */
    private fun normalizeBaseUrl(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty()) return SettingsState.DEFAULT_BANGUMI_API_BASE_URL
        return if (t.endsWith("/")) t else "$t/"
    }
}

/** 首页可配置模块定义（key + 展示名 + 默认是否开启）。 */
enum class HomeModulePref(val key: String, val label: String, val defaultOn: Boolean) {
    TODAY_DECISION("today_decision", "今日决策（今晚看什么）", true),
    SEASONAL_NEW("seasonal_new", "本季新番", true),
    SEASONAL_HOT("seasonal_hot", "时间表", true),
    BACKLOG_OVERVIEW("backlog_overview", "待补池概览", true),
    CONTINUE("continue", "继续看 / 玩 / 读", true),
    SYNC_REMINDER("sync_reminder", "同步提醒", true),
    DAILY_DRAW("daily_draw", "今日补番签", true),
}

/** 首页模块偏好工具。 */
object HomeModulePrefs {
    val DEFAULT_KEYS: Set<String> = HomeModulePref.entries.filter { it.defaultOn }.map { it.key }.toSet()
}

internal const val DEFAULT_MATCH_BRANCH = "standard"
