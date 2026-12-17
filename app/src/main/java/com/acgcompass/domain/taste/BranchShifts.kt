package com.acgcompass.domain.taste

/**
 * 切换口味匹配度分支的预览：拿「为你推荐」前 [total] 部没评过分的作品，按每个分支各算一遍预计评分，
 * 数出换过去以后有几部会变，再挑几部看过的人多的作品举例。
 *
 * @property current 估算时画像用的分支。
 * @property total 参与比较的作品数。
 * @property changes 换到各个别的分支后的变化。
 */
data class BranchShifts(
    val current: TasteMatchBranch,
    val total: Int,
    val changes: Map<TasteMatchBranch, BranchChange>,
)

/** 换到某个分支后：[changed] 部的预计评分会变；[examples] 是举例的几部（按看过的人从多到少）。 */
data class BranchChange(val changed: Int, val examples: List<BranchExample>)

/** 一部作品换分支前后的预计评分（大字，如「8」「≤5」）。 */
data class BranchExample(val title: String, val before: String, val after: String)

/** 弹窗最后那句：前 500 部里有几部会变。 */
fun BranchShifts.changedText(target: TasteMatchBranch): String? {
    val change = changes[target] ?: return null
    return if (change.changed == 0) {
        "「为你推荐」前 $total 部的预计评分都不会变。"
    } else {
        "「为你推荐」前 $total 部里，有 ${change.changed} 部的预计评分会变，其余不变。"
    }
}

/** 一部作品在各分支下的预计评分大字（算不出来为 null）和它的评分人数，用来挑例子。 */
data class BranchHeadlines(val title: String, val votes: Int, val headlines: Map<TasteMatchBranch, String?>)

/**
 * 按每部作品在各分支下的预计评分，数出换到别的分支会变几部，并挑 [exampleCount] 部举例：
 * 先各挑一部往上变和往下变的（都有的话），再按看过的人从多到少补满。当前分支一部都算不出来时返回 null。
 */
fun countBranchShifts(
    current: TasteMatchBranch,
    works: List<BranchHeadlines>,
    exampleCount: Int = DEFAULT_EXAMPLES,
): BranchShifts? {
    val base = works.filter { it.headlines[current] != null }
    if (base.isEmpty()) return null
    val changes = TasteMatchBranch.entries.filter { it != current }.associateWith { branch ->
        val moved = base.filter { w -> w.headlines[branch].let { it != null && it != w.headlines[current] } }
        BranchChange(changed = moved.size, examples = pickExamples(moved, current, branch, exampleCount))
    }
    return BranchShifts(current = current, total = base.size, changes = changes)
}

private fun pickExamples(
    moved: List<BranchHeadlines>,
    from: TasteMatchBranch,
    to: TasteMatchBranch,
    count: Int,
): List<BranchExample> {
    val byVotes = moved.sortedByDescending { it.votes }
    val (up, down) = byVotes.partition { headlineValue(it.headlines[to]) > headlineValue(it.headlines[from]) }
    val firsts = listOfNotNull(up.firstOrNull(), down.firstOrNull())
    val picked = (firsts + byVotes).distinct().take(count).sortedByDescending { it.votes }
    return picked.map { BranchExample(it.title, it.headlines[from].orEmpty(), it.headlines[to].orEmpty()) }
}

/** 「8」→ 8，「≤5」→ 5：只用来分往上还是往下。 */
private fun headlineValue(text: String?): Int = text?.filter(Char::isDigit)?.toIntOrNull() ?: 0

private const val DEFAULT_EXAMPLES = 3
