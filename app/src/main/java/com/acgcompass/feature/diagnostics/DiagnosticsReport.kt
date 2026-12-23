package com.acgcompass.feature.diagnostics

import com.acgcompass.core.common.CrashLog
import com.acgcompass.core.common.logging.LogRedactor
import com.acgcompass.core.network.CapabilityStatus
import com.acgcompass.core.network.NetworkCapability
import com.acgcompass.domain.model.BackgroundTaskStatus
import com.acgcompass.domain.model.TaskStop
import com.acgcompass.feature.tasks.badge
import com.acgcompass.feature.tasks.failedLast
import com.acgcompass.feature.tasks.label
import com.acgcompass.feature.tasks.text
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 诊断信息分几部分，导出前可以逐项勾掉。 */
enum class DiagnosticsSection(val label: String, val description: String) {
    DEVICE("版本与设备", "应用版本、Android 版本、手机型号"),
    NETWORK("网络状况", "本次打开应用以来，各项网络能力最近一次成功、出错的日期和错误类型（不含地址）"),
    TASKS("后台任务", "各后台任务最近的结果、失败原因和被系统停下的原因"),
    CRASHES("闪退记录", "本机记下的闪退和异常：类型和代码位置，不含具体时间"),
    TASTE("口味画像统计", "样本数、回测指标、预计评分的分布汇总，不含作品名和评分明细"),
}

/** 版本与设备。 */
data class DeviceInfo(
    val versionName: String,
    val versionCode: Int,
    val buildType: String,
    val android: String,
    val sdk: Int,
    val device: String,
    val abi: String,
    val language: String,
)

/** 口味画像的统计数字（不含作品名、评分明细）。 */
data class TasteStats(
    val algorithmVersion: Int,
    val branch: String,
    val ratedCount: Int,
    val sampleCount: Int,
    val averageRating: Double?,
    val ratingModel: String?,
    val backtestCount: Int,
    val backtestUpdating: Boolean,
    val backtestMae: Double?,
    val backtestSpearman: Double?,
    val backtestCoupling: Double?,
    /** 回测预计评分的分布：平均、10% / 50% / 90% 分位。 */
    val predictedSpread: Spread?,
    val firstPrepare: String?,
    val latestPrepare: String?,
)

/** 一组数的平均和 10% / 50% / 90% 分位。 */
data class Spread(val mean: Double, val p10: Double, val p50: Double, val p90: Double)

/** 生成诊断信息需要的全部内容；只收已经是摘要的东西，不收账号、凭据和收藏明细。 */
data class DiagnosticsInput(
    val createdAt: Long,
    val device: DeviceInfo,
    val network: Map<NetworkCapability, CapabilityStatus>,
    val tasks: List<BackgroundTaskStatus>,
    val stops: List<TaskStop>,
    val crashes: List<CrashLog.Entry>,
    val taste: TasteStats?,
    /** 本次打开应用以来最近一次 Bangumi 一键登录时授权码的核对方式；没登录过为 null。 */
    val loginCheck: String? = null,
)

/**
 * 把 [DiagnosticsInput] 按勾选的部分写成纯文本。
 *
 * 不含：账号、用户名、Token、Key、短评原文、作品名、私密收藏、请求地址和请求日志、精确时间（时间只写到日期）。
 * 内容本来就只取摘要，最后再整体过一遍 [sanitize]（凭据样式的字符串、网址、邮箱都换成占位），双保险。
 */
object DiagnosticsReport {
    fun render(
        input: DiagnosticsInput,
        sections: Set<DiagnosticsSection>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String {
        val day = { at: Long -> DAY.format(Instant.ofEpochMilli(at).atZone(zone)) }
        val text = buildString {
            appendLine("Hoshimi 诊断信息（${day(input.createdAt)}）")
            DiagnosticsSection.entries.filter { it in sections }.forEach { section ->
                appendLine()
                appendLine("【${section.label}】")
                when (section) {
                    DiagnosticsSection.DEVICE -> device(input.device)
                    DiagnosticsSection.NETWORK -> {
                        network(input.network, day)
                        input.loginCheck?.let { appendLine("最近一次登录：$it") }
                    }
                    DiagnosticsSection.TASKS -> tasks(input.tasks, input.stops, day)
                    DiagnosticsSection.CRASHES -> crashes(input.crashes)
                    DiagnosticsSection.TASTE -> taste(input.taste)
                }
            }
            if (sections.isEmpty()) appendLine("\n（没有勾选任何部分）")
        }
        return sanitize(text)
    }

    /** 凭据样式的字符串掩码、网址和邮箱换成占位。 */
    fun sanitize(text: String): String = LogRedactor.redact(text)
        .replace(URL, "<地址>")
        .replace(EMAIL, "<邮箱>")

    private fun StringBuilder.device(d: DeviceInfo) {
        appendLine("应用：${d.versionName}（${d.versionCode}，${d.buildType}）")
        appendLine("Android：${d.android}（API ${d.sdk}）")
        appendLine("设备：${d.device}，${d.abi}")
        appendLine("语言：${d.language}")
    }

    private fun StringBuilder.network(status: Map<NetworkCapability, CapabilityStatus>, day: (Long) -> String) {
        if (status.isEmpty()) {
            appendLine("本次打开应用以来还没有联网记录")
            return
        }
        NetworkCapability.entries.forEach { capability ->
            val s = status[capability] ?: return@forEach
            val ok = s.lastSuccessAt?.let { "最近成功 ${day(it)}" } ?: "没有成功过"
            val failure = s.lastFailureAt?.let { at ->
                val code = s.lastFailureCode?.let { "，$it" }.orEmpty()
                "；最近出错 ${day(at)}（${s.lastFailure?.label ?: "原因不明"}$code）"
            }.orEmpty()
            appendLine("${capability.label}：$ok$failure")
        }
    }

    private fun StringBuilder.tasks(tasks: List<BackgroundTaskStatus>, stops: List<TaskStop>, day: (Long) -> String) {
        tasks.forEach { t ->
            val parts = buildList {
                add(t.badge().text())
                t.lastSuccessAt?.let { add("上次成功 ${day(it)}") }
                if (t.failedLast()) add("上次失败 ${t.lastFailureAt?.let(day).orEmpty()}：${t.lastError ?: "原因不明"}")
                t.lastSummary?.takeIf { it.isNotBlank() }?.let { add("结果：$it") }
                t.pendingNote?.let { add(it) }
                if (t.disabled) add("已关闭")
            }
            appendLine("${t.kind.label()}：${parts.joinToString("；")}")
        }
        appendLine("最近被系统停下（新的在前，最多 $MAX_STOPS 条）：")
        if (stops.isEmpty()) appendLine("  没有记录")
        stops.take(MAX_STOPS).forEach { appendLine("  ${day(it.stoppedAt)} ${it.worker.label}：${it.reason}") }
    }

    private fun StringBuilder.crashes(entries: List<CrashLog.Entry>) {
        if (entries.isEmpty()) {
            appendLine("没有记录")
            return
        }
        entries.asReversed().forEach { e ->
            // 记录头是「yyyy-MM-dd HH:mm:ss · 类型」：只留日期和类型。
            appendLine("${e.header.take(DATE_LENGTH)} ·${e.header.substringAfter("·", "")}")
            appendLine("  ${crashSummary(e.summary)}")
            e.detail.map { it.trim() }
                .filter { it.startsWith("at ") || it.startsWith(CAUSED_BY) }
                .take(MAX_FRAMES)
                .forEach { appendLine("    ${keptFrame(it)}") }
        }
    }

    private fun StringBuilder.taste(t: TasteStats?) {
        if (t == null) {
            appendLine("还没有口味画像")
            return
        }
        appendLine("算法版本：${t.algorithmVersion}；分支：${t.branch}")
        appendLine("评过分：${t.ratedCount} 部；参与画像：${t.sampleCount} 部；平均分：${t.averageRating.fmt()}")
        appendLine("评分模型：${t.ratingModel ?: "评分还不够，没有建"}")
        val state = if (t.backtestUpdating) "（正在更新）" else ""
        appendLine(
            "回测：${t.backtestCount} 部$state；平均差 ${t.backtestMae.fmt(2)}；" +
                "排序相关 ${t.backtestSpearman.fmt(2)}；匹配度与评分的关联 ${t.backtestCoupling.fmt(2)}",
        )
        t.predictedSpread?.let { s ->
            appendLine("回测预计评分分布：平均 ${s.mean.fmt()}，10% ${s.p10.fmt()}，中位 ${s.p50.fmt()}，90% ${s.p90.fmt()}")
        }
        t.firstPrepare?.let { appendLine("这次打开后第一次准备画像：$it") }
        t.latestPrepare?.let { appendLine("最近一次准备画像：$it") }
    }

    /**
     * 闪退记录的一行说明：异常是「类型: 消息（线程 x）」，只留类型和线程（消息里可能带作品名、地址等）；
     * 系统记下的退出原因是应用自己写的说明，原样保留。
     */
    internal fun crashSummary(summary: String): String {
        val thread = THREAD.find(summary)?.value.orEmpty()
        val body = summary.removeSuffix(thread)
        return if (EXCEPTION.matches(body)) exceptionType(body) + thread else summary
    }

    private fun Double?.fmt(digits: Int = 1): String = this?.let { "%.${digits}f".format(it) } ?: "—"

    private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val URL = Regex("""(?i)\b(?:https?|wss?)://[^\s，。；）)]+""")
    private val EMAIL = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val THREAD = Regex("""（线程 [^）]*）$""")
    private val EXCEPTION = Regex("""^[A-Za-z_$][\w$]*(?:\.[A-Za-z_$][\w$]*)+(?::.*)?$""", RegexOption.DOT_MATCHES_ALL)
    private const val DATE_LENGTH = 10
    private const val MAX_FRAMES = 12
    private const val MAX_STOPS = 20
}

/** 「Caused by: 类型: 消息」只留类型：异常消息里可能带作品名、地址等；「at …」原样保留。 */
private fun keptFrame(line: String): String =
    if (line.startsWith(CAUSED_BY)) CAUSED_BY + exceptionType(line.removePrefix(CAUSED_BY)) else line

private fun exceptionType(text: String): String = text.substringBefore(':').trim()

private const val CAUSED_BY = "Caused by: "
