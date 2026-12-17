package com.acgcompass.feature.diagnostics

import com.acgcompass.core.common.CrashLog
import com.acgcompass.core.network.CapabilityStatus
import com.acgcompass.core.network.NetworkCapability
import com.acgcompass.core.network.NetworkOutcome
import com.acgcompass.domain.model.BackgroundTaskKind
import com.acgcompass.domain.model.BackgroundTaskStatus
import com.acgcompass.domain.model.BackgroundWorker
import com.acgcompass.domain.model.TaskStop
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 诊断信息不能带出账号、凭据、地址、作品名和精确时间：输入里故意塞满这些，导出全文里一个都不能有；
 * 排查要用的类型、代码位置、日期和统计数字要留着。
 */
class DiagnosticsReportTest : StringSpec({
    val zone = ZoneId.of("Asia/Shanghai")
    val at = ZonedDateTime.of(2026, 12, 17, 14, 37, 52, 0, zone).toInstant().toEpochMilli()
    val token = "abcdEFGH1234ijklMNOP5678qrst"
    val fakeKey = "S3cr3tValueForBangumi0099"
    val worker = "my-relay.example.workers.dev"
    val username = "kaguratest"
    val title = "葬送的芙莉莲"

    val input = DiagnosticsInput(
        createdAt = at,
        device = DeviceInfo("0.54.0", 100, "release", "15", 35, "Google Pixel 8", "arm64-v8a", "zh-CN"),
        network = mapOf(
            NetworkCapability.BANGUMI_ACCOUNT to CapabilityStatus(
                lastSuccessAt = at,
                lastSuccessHost = worker,
                lastFailureAt = at,
                lastFailure = NetworkOutcome.UNAUTHORIZED,
                lastFailureCode = 401,
                lastFailureHost = worker,
            ),
        ),
        tasks = listOf(
            BackgroundTaskStatus(
                BackgroundTaskKind.SYNC,
                lastSuccessAt = at - 3_600_000L,
                lastFailureAt = at,
                lastError = "Authorization: Bearer $token 被拒绝，地址 https://$worker/sync/v0/users/$username?token=$token",
                lastSummary = "client_secret=$fakeKey，联系 someone@example.com",
            ),
        ),
        stops = listOf(TaskStop(BackgroundWorker.FEATURE_ENRICHMENT, 5, at)),
        crashes = listOf(
            CrashLog.Entry(
                "2026-12-17 14:37:52 · 闪退",
                "java.lang.IllegalStateException: $title not found for $username（线程 main）",
                listOf(
                    "java.lang.IllegalStateException: $title not found for $username",
                    "\tat com.acgcompass.feature.detail.DetailViewModel.load(DetailViewModel.kt:120)",
                    "Caused by: java.io.IOException: https://api.bgm.tv/v0/users/$username/collections",
                    "\tat okhttp3.RealCall.execute(RealCall.kt:10)",
                ),
            ),
        ),
        taste = TasteStats(
            algorithmVersion = 6,
            branch = "常规",
            ratedCount = 80,
            sampleCount = 78,
            averageRating = 7.24,
            ratingModel = "gate2|fit4，用了 70 部",
            backtestCount = 78,
            backtestUpdating = false,
            backtestMae = 0.8512,
            backtestSpearman = 0.553,
            backtestCoupling = 0.41,
            predictedSpread = Spread(7.1, 5.9, 7.2, 8.3),
            firstPrepare = "画像从存档读取 42 毫秒；回测从存档读取",
            latestPrepare = null,
        ),
    )

    "nothing identifying or secret leaks into the full export" {
        val text = DiagnosticsReport.render(input, DiagnosticsSection.entries.toSet(), zone)
        listOf(token, fakeKey, worker, username, title, "someone@example.com", "api.bgm.tv", "https://")
            .forEach { text shouldNotContain it }
        // 时间只写到日期：全文里没有「时:分」。
        Regex("""\d{1,2}:\d{2}""").containsMatchIn(text.replace(Regex("""\.kt:\d+"""), "")) shouldBe false
    }

    "what is needed for troubleshooting stays" {
        val text = DiagnosticsReport.render(input, DiagnosticsSection.entries.toSet(), zone)
        text shouldContain "Hoshimi 诊断信息（2026-12-17）"
        text shouldContain "应用：0.54.0（100，release）"
        text shouldContain "个人同步：最近成功 2026-12-17；最近出错 2026-12-17（未授权，401）"
        text shouldContain "2026-12-17 补作品资料：电量低"
        text shouldContain "2026-12-17 · 闪退"
        text shouldContain "java.lang.IllegalStateException（线程 main）"
        text shouldContain "at com.acgcompass.feature.detail.DetailViewModel.load(DetailViewModel.kt:120)"
        text shouldContain "Caused by: java.io.IOException"
        text shouldContain "回测：78 部；平均差 0.85；排序相关 0.55；匹配度与评分的关联 0.41"
        text shouldContain "这次打开后第一次准备画像：画像从存档读取 42 毫秒；回测从存档读取"
    }

    "unchecked sections are left out" {
        val text = DiagnosticsReport.render(input, setOf(DiagnosticsSection.DEVICE), zone)
        text shouldContain "【版本与设备】"
        text shouldNotContain "【后台任务】"
        text shouldNotContain "【闪退记录】"
        DiagnosticsReport.render(input, emptySet(), zone) shouldContain "没有勾选任何部分"
    }

    "system exit summaries written by the app are kept as they are" {
        DiagnosticsReport.crashSummary("退出时应用在后台，占用内存约 210 MB") shouldBe "退出时应用在后台，占用内存约 210 MB"
        DiagnosticsReport.crashSummary("java.lang.OutOfMemoryError: Failed to allocate（线程 pool-3）") shouldBe
            "java.lang.OutOfMemoryError（线程 pool-3）"
    }
})
