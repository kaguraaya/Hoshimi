package com.acgcompass.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** 「去获取 Key / Token」按钮，下面可带一句说明（例如需要什么网络）。只打开服务商的页面，不带任何凭据。 */
@Composable
internal fun KeyLinkButton(link: KeyLink, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        DocLinkButton(url = link.url, onOpenDoc = onOpen, label = link.label)
        link.note?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
    }
}
