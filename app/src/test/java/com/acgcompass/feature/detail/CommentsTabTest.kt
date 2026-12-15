package com.acgcompass.feature.detail

import com.acgcompass.domain.ai.RadarSummarySource
import com.acgcompass.domain.ai.SpoilerLevel
import com.acgcompass.domain.ai.SpoilerRadarOutput
import com.acgcompass.domain.ai.SpoilerRadarResult
import com.acgcompass.domain.model.AiGenerator
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain

/** 评论摘要的几种状态：加载中、没连上、显示旧短评、真的没有短评，以及 AI 摘要的来源标注。 */
class CommentsTabTest : StringSpec({
    val now = 10L * 24 * 60 * 60 * 1000

    fun radar(sources: List<RadarSummarySource>) = SpoilerRadarResult(
        workId = "1",
        output = SpoilerRadarOutput(pros = listOf("节奏紧凑")),
        generator = AiGenerator.AI,
        requestedLevel = SpoilerLevel.NO_SPOILER,
        effectiveLevel = SpoilerLevel.NO_SPOILER,
        summarySources = sources,
        generatedAt = 0L,
    )

    "loading before anything arrives" {
        val tab = commentsTab(DetailExtras(bangumiLoad = ExtrasLoad.LOADING), radar = null, now = now)
        tab.status shouldBe TabStatus.LOADING
    }

    "failed with nothing to show offers a retry and says other sections are fine" {
        val tab = commentsTab(
            DetailExtras(bangumiLoad = ExtrasLoad.LOADED, commentsFailed = true),
            radar = null,
            now = now,
        )
        tab.status shouldBe TabStatus.FAILED
        tab.body shouldContain "next.bgm.tv"
        tab.body shouldContain "其它内容不受影响"
    }

    "failed refresh with cached comments says how old they are" {
        val tab = commentsTab(
            DetailExtras(
                bangumiLoad = ExtrasLoad.LOADED,
                comments = listOf("小明 · 8分：好看"),
                commentsFailed = true,
                commentsCachedAt = now - 3L * 24 * 60 * 60 * 1000,
            ),
            radar = null,
            now = now,
        )
        tab.status shouldBe TabStatus.FAILED
        tab.body shouldContain "3 天前存下的短评"
        tab.body shouldContain "好看"
    }

    "fresh comments show without any note" {
        val tab = commentsTab(
            DetailExtras(bangumiLoad = ExtrasLoad.LOADED, comments = listOf("小明 · 8分：好看")),
            radar = null,
            now = now,
        )
        tab.status shouldBe TabStatus.READY
        tab.body shouldNotContain "没连上"
    }

    "loaded with no comments says there are none yet" {
        val tab = commentsTab(DetailExtras(bangumiLoad = ExtrasLoad.LOADED), radar = null, now = now)
        tab.body shouldBe "Bangumi 上还没有这部作品的短评。"
    }

    "failed comments with a review summary keeps the summary and says comments are missing" {
        val tab = commentsTab(
            DetailExtras(bangumiLoad = ExtrasLoad.LOADED, commentsFailed = true),
            radar = radar(listOf(RadarSummarySource.TAG_STATS, RadarSummarySource.AI)),
            now = now,
        )
        tab.body shouldContain "下面只有口碑摘要"
        tab.body shouldContain "节奏紧凑"
    }

    "ai summary only claims comments when comments were really used" {
        reviewSummary(radar(listOf(RadarSummarySource.PUBLIC_REVIEWS, RadarSummarySource.AI))) shouldContain
            "AI 根据短评和标签"
        val withoutComments = reviewSummary(radar(listOf(RadarSummarySource.TAG_STATS, RadarSummarySource.AI)))
        withoutComments shouldContain "这次没有拿到短评"
        withoutComments shouldNotContain "根据短评"
    }
})
