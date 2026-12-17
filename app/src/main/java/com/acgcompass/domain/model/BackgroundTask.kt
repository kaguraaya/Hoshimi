package com.acgcompass.domain.model

/** 设置里「后台任务」页列出的任务。[key] 是记录里的主键，不能改。 */
enum class BackgroundTaskKind(val key: String) {
    SYNC("bangumi_sync"),
    OUTBOX("bangumi_outbox"),
    FEATURE_ENRICHMENT("feature_enrichment"),
    RATING_BACKFILL("rating_backfill"),
    CACHE_FILL("cache_fill"),
    POOL_EXPAND("local_pool_expand"),
    AUTO_BACKUP("auto_backup"),
    DETAIL_EXTRAS("detail_extras"),
    DETAIL_RATINGS("detail_ratings"),
    ;

    companion object {
        fun fromKey(key: String): BackgroundTaskKind? = entries.firstOrNull { it.key == key }
    }
}

/** 一类后台任务现在的状况。时间都是毫秒时间戳，没有就是 null。 */
data class BackgroundTaskStatus(
    val kind: BackgroundTaskKind,
    val running: Boolean = false,
    val lastStartedAt: Long? = null,
    val lastSuccessAt: Long? = null,
    val lastFailureAt: Long? = null,
    val lastError: String? = null,
    val lastSummary: String? = null,
    /** 下一次按计划运行的时间；没有计划（只在需要时运行）为 null。 */
    val nextRunAt: Long? = null,
    /** 还没完成的条目（例如待推送的记录、等着重试的补评分），没有为 null。 */
    val pendingNote: String? = null,
    /** 任务是否已关闭（对应设置开关关掉）。 */
    val disabled: Boolean = false,
    /** 能否在页面上手动重试。 */
    val retryable: Boolean = true,
    /**
     * 失败原因是否仍然有效。有的任务（同步、自动备份）成功后会清掉失败原因，原页面只要有原因就显示失败；
     * 这里跟着原页面的口径。为 null 时按失败时间是否晚于成功时间判断。
     */
    val errorCurrent: Boolean? = null,
    /** 补充公共缓存的各来源进度，和「缓存管理」页显示的是同一份记录。 */
    val cacheRuns: List<com.acgcompass.domain.cache.CacheFillRun> = emptyList(),
    /** 最近一次被系统停下（省电、没网、到了运行时限等）；没有记录为 null。 */
    val lastStop: TaskStop? = null,
)

/**
 * 在后台跑的各个 WorkManager 任务。[kind] 是它在「后台任务」页对应的卡片；为 null 的没有单独卡片，
 * 被停下时只在页面底部和诊断信息里列出。[key] 存在记录里，不能改。
 */
enum class BackgroundWorker(val key: String, val kind: BackgroundTaskKind?, val label: String) {
    SYNC("bangumi_sync", BackgroundTaskKind.SYNC, "同步 Bangumi 收藏"),
    OUTBOX("bangumi_outbox", BackgroundTaskKind.OUTBOX, "推送到 Bangumi"),
    WISH_SYNC("bangumi_wish_sync", null, "把想看推送到 Bangumi"),
    FEATURE_ENRICHMENT("feature_enrichment", BackgroundTaskKind.FEATURE_ENRICHMENT, "补作品资料"),
    RATING_BACKFILL("rating_backfill", BackgroundTaskKind.RATING_BACKFILL, "补其它平台评分"),
    CACHE_FILL("cache_fill", BackgroundTaskKind.CACHE_FILL, "补充公共缓存"),
    AUTO_BACKUP("auto_backup", BackgroundTaskKind.AUTO_BACKUP, "自动备份"),
    TASTE_VALIDATION("taste_profile_validation", null, "检查口味画像是否最新"),
    ;

    companion object {
        fun fromKey(key: String): BackgroundWorker? = entries.firstOrNull { it.key == key }
    }
}

/** 一次后台工作被系统停下：[reasonCode] 是 WorkManager 给的停止原因（见 [stopReasonText]）。 */
data class TaskStop(val worker: BackgroundWorker, val reasonCode: Int, val stoppedAt: Long) {
    val reason: String get() = stopReasonText(reasonCode)
}

/** WorkManager 给出的停止原因（`ListenableWorker.getStopReason()`）→ 给用户看的说明。 */
@Suppress("MagicNumber", "CyclomaticComplexMethod") // 取值来自 WorkInfo.STOP_REASON_* 常量，逐个对应
fun stopReasonText(code: Int): String = when (code) {
    1 -> "被应用取消"
    2 -> "被系统让位给其它任务"
    3 -> "超过了系统给后台任务的运行时限"
    4 -> "设备状态变化"
    5 -> "电量低"
    6 -> "不在充电"
    7 -> "网络断开或切换"
    8 -> "设备不再空闲"
    9 -> "存储空间不足"
    10 -> "后台运行配额用完"
    11 -> "系统限制了这个应用的后台运行"
    12 -> "应用进入了待机分组"
    13 -> "被用户停止"
    14 -> "系统正在处理其它事务"
    15 -> "系统预计你很快会打开应用"
    else -> "系统没有给出原因"
}
