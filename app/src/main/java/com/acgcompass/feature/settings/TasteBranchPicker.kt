package com.acgcompass.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.acgcompass.app.navigation.ShellChoiceDialog
import com.acgcompass.core.designsystem.OptionList
import com.acgcompass.domain.taste.BranchShifts
import com.acgcompass.domain.taste.TasteMatchBranch
import com.acgcompass.domain.taste.changedText

/**
 * 口味匹配度算法的选择。点别的算法时，有对比结果就先弹出对比（举几部作品换过去前后的预计评分，
 * 再说「为你推荐」前几部里有多少部会变），确认后才切换；还没有对比结果时直接切换。
 */
@Composable
internal fun TasteBranchPicker(card: PrivacyCardState, actions: SettingsActions) {
    val branch = TasteMatchBranch.fromKey(card.tasteMatchBranch)
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    val shifts = card.branchShifts?.takeIf { it.current == branch }
    OptionList(
        title = "口味匹配度算法",
        options = TasteMatchBranch.entries,
        selected = branch,
        label = { it.label },
        onSelect = { target ->
            when {
                target == branch -> Unit
                shifts?.changes?.containsKey(target) == true -> pending = target.key
                else -> actions.onSetTasteMatchBranch(target.key)
            }
        },
    )
    Text(
        text = branch.description,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val target = pending?.let(TasteMatchBranch::fromKey)
    if (target != null && shifts != null) {
        BranchSwitchDialog(
            shifts = shifts,
            target = target,
            onConfirm = {
                pending = null
                actions.onSetTasteMatchBranch(target.key)
            },
            onDismiss = { pending = null },
        )
    }
}

@Composable
internal fun BranchSwitchDialog(
    shifts: BranchShifts,
    target: TasteMatchBranch,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val examples = shifts.changes[target]?.examples.orEmpty()
    ShellChoiceDialog(
        icon = Icons.Outlined.Tune,
        title = "切换到「${target.label}」？",
        onDismissRequest = onDismiss,
        actions = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilledTonalButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("取消") }
                Button(onClick = onConfirm, modifier = Modifier.weight(1f)) { Text("切换") }
            }
        },
    ) {
        Text(
            target.description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (examples.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "预计你会打（${shifts.current.label} → ${target.label}）",
                    style = MaterialTheme.typography.labelLarge,
                )
                examples.forEach { example ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "《${example.title}》",
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "${example.before} → ${example.after}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
        shifts.changedText(target)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }
}
