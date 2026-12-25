package com.acgcompass.app.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.acgcompass.core.ui.BlockObscuredTouches

/**
 * 登录了却同步不了收藏时，问要不要经登录中转同步。点对话框外面等同于「暂不」：这次登录以来不再弹出，
 * 以后可以在「设置 → 数据源 → Bangumi」里自己打开。
 */
@Composable
fun RelaySyncOfferDialog(reason: String, onAnswer: (enable: Boolean) -> Unit) {
    ShellChoiceDialog(
        icon = Icons.Outlined.CloudSync,
        title = "经登录中转同步收藏？",
        onDismissRequest = { onAnswer(false) },
        actions = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilledTonalButton(onClick = { onAnswer(false) }, modifier = Modifier.weight(1f)) { Text("暂不") }
                Button(onClick = { onAnswer(true) }, modifier = Modifier.weight(1f)) { Text("开启并同步") }
            }
        },
    ) {
        BlockObscuredTouches()
        Text(reason, style = MaterialTheme.typography.bodyLarge)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DialogPoint(Icons.Outlined.Shield, "账号信息和收藏经登录中转服务交给 Bangumi 官方；中转服务不保存，但服务商可能保留你的访问日志")
            DialogPoint(Icons.Outlined.Public, "作品资料、搜索和评分照旧走现在的 API 地址")
            DialogPoint(Icons.Outlined.Settings, "随时可以在「设置 → 数据源 → Bangumi」关掉")
        }
    }
}
