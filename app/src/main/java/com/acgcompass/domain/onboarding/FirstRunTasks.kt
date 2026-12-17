package com.acgcompass.domain.onboarding

import com.acgcompass.domain.taste.PersonalDivergenceModel
import com.acgcompass.domain.taste.TasteBacktest

/** 新手任务的步骤，顺序即首页卡片上的顺序。[key] 用于记录「打开过哪个页面」，不得改名。 */
enum class FirstRunStep(val key: String, val title: String, val optional: Boolean = false) {
    RATE("rate", "评几部看过的动画"),
    PROFILE("taste_profile", "看看「我的 → 口味画像」"),
    AI_TAGS("ai_tags", "用 AI 细分标签（可选）", optional = true),
    RECOMMEND("recommendations", "知道「为你推荐」在哪"),
    BACKUP("backup", "知道备份在哪"),
}

/** 新手任务每一步点进去的地方。 */
enum class FirstRunDestination { QUICK_RATE, TASTE_PROFILE, AI_SETTINGS, DISCOVER_RANKING, BACKUP }

/**
 * 首页新手任务卡的状态。
 *
 * @property collapsed 用户点了「收起」：卡片折叠成一行，点开还能展开。
 * @property hiddenByUser 用户点了「不再显示」：首页不显示，「我的」里在没做完时留一个重新打开的入口。
 */
data class FirstRunTasks(
    val visible: Boolean,
    val ratedAnime: Int,
    val aiConfigured: Boolean,
    val done: Set<FirstRunStep>,
    val collapsed: Boolean = false,
    val hiddenByUser: Boolean = false,
) {
    val requiredTotal: Int get() = FirstRunStep.entries.count { !it.optional }
    val requiredDone: Int get() = done.count { !it.optional }
    val allRequiredDone: Boolean get() = requiredDone == requiredTotal

    /** 下一步：先做必做的，必做的都做完了再提可选的；全做完了为 null。 */
    val nextStep: FirstRunStep?
        get() = FirstRunStep.entries.firstOrNull { !it.optional && it !in done }
            ?: FirstRunStep.entries.firstOrNull { it !in done }

    /** 「我的」里要不要放重新打开的入口：只在用户关掉了、又还没做完的时候。 */
    val offerReopen: Boolean get() = hiddenByUser && !allRequiredDone

    /** 每一步点进去的地方。AI 那一步：还没填 AI Key 先去填，填了再去口味画像页开始细分。 */
    fun destinationOf(step: FirstRunStep): FirstRunDestination = when (step) {
        FirstRunStep.RATE -> FirstRunDestination.QUICK_RATE
        FirstRunStep.PROFILE -> FirstRunDestination.TASTE_PROFILE
        FirstRunStep.AI_TAGS -> if (aiConfigured) FirstRunDestination.TASTE_PROFILE else FirstRunDestination.AI_SETTINGS
        FirstRunStep.RECOMMEND -> FirstRunDestination.DISCOVER_RANKING
        FirstRunStep.BACKUP -> FirstRunDestination.BACKUP
    }

    /** 每一步下面那行说明，按当前进度写。 */
    fun hint(step: FirstRunStep): String = when (step) {
        FirstRunStep.RATE -> when {
            ratedAnime >= BACKTEST_MIN_RATED -> "已评 $ratedAnime 部，预计评分和回测都能看了。"
            ratedAnime >= PREDICTION_MIN_RATED ->
                "已评 $ratedAnime 部，已经能看到预计评分；评满 $BACKTEST_MIN_RATED 部还能看到回测。"
            else ->
                "已评 $ratedAnime 部。评过分就能生成口味画像；评满 $PREDICTION_MIN_RATED 部能看到「预计你会打几分」。"
        }
        FirstRunStep.PROFILE -> "看看你常看什么，以及评分、标签和推荐之间是什么关系。"
        FirstRunStep.AI_TAGS -> if (aiConfigured) {
            "已经填了 AI Key，可以在口味画像页开始细分。"
        } else {
            "建议用：把本地分不准的社区标签交给 AI 细分，画像会更准。要先在设置里填你自己的 AI Key，会产生少量费用；不开也能用。"
        }
        FirstRunStep.RECOMMEND ->
            "在「发现 → 为你推荐」：按你的口味给作品库排序。现在评分还少，排得不准，先知道在哪、有什么用就行；" +
                "评满 $BACKTEST_MIN_RATED 部以后再常来看。"
        FirstRunStep.BACKUP -> "数据只存在这台设备上，在「我的 → 备份与导出」里可以导出备份。"
    }

    companion object {
        /** 预计评分至少要有几部打过分（带社区评分）的作品，和评分模型的门槛是同一个数。 */
        const val PREDICTION_MIN_RATED = PersonalDivergenceModel.MIN_SAMPLES

        /** 已评作品的回测至少要有几部打过分的作品，和回测的门槛是同一个数。 */
        const val BACKTEST_MIN_RATED = TasteBacktest.MIN_RATED

        const val MODE_AUTO = "auto"
        const val MODE_SHOWN = "shown"
        const val MODE_HIDDEN = "hidden"
    }
}

/**
 * 根据记录算出新手任务的状态。自动模式只给新用户显示：打过分的动画少于 [FirstRunTasks.BACKTEST_MIN_RATED] 部
 * 且必做的步骤没做完；老用户升级后不会突然多出这张卡。
 */
fun firstRunTasksOf(
    mode: String,
    seen: Set<String>,
    ratedAnime: Int,
    aiConfigured: Boolean,
    collapsed: Boolean = false,
): FirstRunTasks {
    val done = buildSet {
        if (ratedAnime >= FirstRunTasks.PREDICTION_MIN_RATED) add(FirstRunStep.RATE)
        if (aiConfigured) add(FirstRunStep.AI_TAGS)
        FirstRunStep.entries.filter { it.key in seen }.forEach(::add)
    }
    val draft = FirstRunTasks(
        visible = false,
        ratedAnime = ratedAnime,
        aiConfigured = aiConfigured,
        done = done,
        collapsed = collapsed,
        hiddenByUser = mode == FirstRunTasks.MODE_HIDDEN,
    )
    val visible = when (mode) {
        FirstRunTasks.MODE_SHOWN -> true
        FirstRunTasks.MODE_HIDDEN -> false
        else -> ratedAnime < FirstRunTasks.BACKTEST_MIN_RATED && !draft.allRequiredDone
    }
    return draft.copy(visible = visible)
}
