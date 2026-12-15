package com.acgcompass.feature.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.acgcompass.core.designsystem.FlatCard
import com.acgcompass.domain.onboarding.FirstRunStep
import com.acgcompass.domain.onboarding.FirstRunTasks

/**
 * 首页新手任务卡：评几部看过的动画 → 看口味画像 →（可选）AI 细分标签 → 知道「为你排行」在哪 → 知道备份在哪。
 * 平时只展开下一步的说明，其余每步一行；「收起」折叠成一行，点一下再展开；「不再显示」才从首页拿掉。
 */
@Composable
fun FirstRunTasksCard(tasks: FirstRunTasks, actions: FirstRunCardActions, modifier: Modifier = Modifier) {
    if (tasks.collapsed) {
        CollapsedTasks(tasks = tasks, onExpand = { actions.onCollapsedChange(false) }, modifier = modifier)
        return
    }
    FlatCard(
        modifier = modifier,
        title = if (tasks.allRequiredDone) "新手任务都完成了" else "新手任务 ${tasks.requiredDone}/${tasks.requiredTotal}",
        icon = Icons.Outlined.Flag,
        trailing = { TextButton(onClick = { actions.onCollapsedChange(true) }) { Text("收起") } },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val next = tasks.nextStep
            FirstRunStep.entries.forEach { step ->
                StepRow(
                    step = step,
                    done = step in tasks.done,
                    hint = if (step == next) tasks.hint(step) else null,
                    onClick = { actions.onOpen(tasks.destinationOf(step)) },
                )
            }
            TextButton(onClick = actions.onHide, modifier = Modifier.align(Alignment.End)) { Text("不再显示") }
        }
    }
}

/** 折叠后的一行：进度和下一步，点一下展开。 */
@Composable
private fun CollapsedTasks(tasks: FirstRunTasks, onExpand: () -> Unit, modifier: Modifier = Modifier) {
    val next = tasks.nextStep
    val summary = when {
        next == null -> "新手任务都完成了"
        else -> "新手任务 ${tasks.requiredDone}/${tasks.requiredTotal} · 下一步：${next.title}"
    }
    FlatCard(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClickLabel = "展开新手任务", onClick = onExpand),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Flag,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Text(
                summary,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.Outlined.ExpandMore,
                contentDescription = "展开",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StepRow(step: FirstRunStep, done: Boolean, hint: String?, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = if (hint == null) Alignment.CenterVertically else Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = if (done) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
            contentDescription = if (done) "已完成" else "未完成",
            tint = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                step.title,
                style = MaterialTheme.typography.bodyMedium,
                color = if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            if (hint != null) {
                Text(
                    hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
