package com.acgcompass.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.acgcompass.core.designsystem.FlatDivider
import com.acgcompass.core.designsystem.FlatTextField
import com.acgcompass.core.designsystem.OptionList
import com.acgcompass.core.designsystem.PrismCard
import com.acgcompass.core.ui.BlockObscuredTouches

// endregion

// region Bangumi API 地址

/**
 * Bangumi API 地址配置卡，使用单个下拉框选择官方、社区或自定义地址。
 * 下拉选项：官方 API（默认）/ 社区反代候选 / 自定义 API 地址。
 * 选「自定义」才显示输入框；非官方地址显示风险提示与 Token 同意开关（底层保护逻辑不变）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BangumiApiConfigCard(state: BangumiApiUiState, actions: SettingsActions, modifier: Modifier = Modifier) {
    val officialOption = "官方 API（默认）"
    val customOption = "自定义 API 地址"
    // 选项：官方 + 候选 + 自定义。
    val options = buildList {
        add(officialOption)
        state.candidates.forEach { (label, _) -> add("$label（社区反代）") }
        add(customOption)
    }
    val currentLabel = when (state.mode) {
        BangumiApiMode.OFFICIAL -> officialOption
        BangumiApiMode.CUSTOM -> customOption
        BangumiApiMode.COMMUNITY ->
            state.candidates
                .firstOrNull { it.second.trimEnd('/') == state.baseUrl.trimEnd('/') }
                ?.let { "${it.first}（社区反代）" } ?: customOption
    }
    var customMode by remember(state.mode) { mutableStateOf(state.mode == BangumiApiMode.CUSTOM) }

    PrismCard(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BangumiApiHeader(state.baseUrl)
            OptionList(
                title = "API 地址",
                options = options,
                selected = if (customMode) customOption else currentLabel,
                label = { it },
                onSelect = { option ->
                    when (option) {
                        officialOption -> {
                            customMode = false
                            actions.onUseOfficialBangumiApi()
                        }
                        customOption -> customMode = true
                        else -> {
                            customMode = false
                            val index = options.indexOf(option) - 1
                            state.candidates.getOrNull(index)?.let {
                                actions.onSelectBangumiCandidate(it.second)
                            }
                        }
                    }
                },
            )
            if (customMode) {
                BangumiCustomUrlEditor(state.customDraft, actions)
            }
            if (!state.isOfficial) {
                BangumiProxyWarning(state, actions.onBangumiConsentChange)
            }
            androidx.compose.material3.TextButton(onClick = actions.onOpenNetworkStatus) {
                Text("检测各项网络（资料、Staff、短评、登录分别测）")
            }
        }
    }
}

@Composable
internal fun BangumiApiHeader(baseUrl: String) {
    Text("Bangumi API 地址", style = MaterialTheme.typography.titleMedium)
    Text(
        "当前：$baseUrl",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
        "官方地址在部分网络环境可能无法直连，可改用社区反代或自建反代。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun BangumiCustomUrlEditor(customDraft: String, actions: SettingsActions) {
    FlatTextField(
        value = customDraft,
        onValueChange = actions.onBangumiCustomUrlChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text("自定义 API 地址") },
        placeholder = { Text("https://your-proxy.example.com/") },
    )
    Button(onClick = actions.onSaveBangumiCustomUrl, modifier = Modifier.fillMaxWidth()) {
        Text("保存自定义地址", maxLines = 1)
    }
}

@Composable
internal fun BangumiProxyWarning(state: BangumiApiUiState, onConsentChange: (Boolean) -> Unit) {
    FlatDivider()
    if (state.tokenNotForwarded) {
        // 已知 / 实测不转发登录凭据的地址：同意也没用，不给开关，直接说明。
        Text(
            "这是第三方反代，只用来获取搜索、作品资料、Staff 这些公开内容。实测它不会把登录凭据转给 Bangumi，" +
                "所以经它不能同步收藏，你的登录凭据也不会发给它。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.loggedIn) {
            Text(
                "你已经登录，登录本身不受影响；要同步收藏，需要能直连官方地址时切回官方（或改用会转发登录凭据的自建反代）。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        return
    }
    Text(
        "这是第三方反代。搜索、作品资料、Staff 这些公开内容会经过它取；" +
            "你的登录凭据默认不发给它，所以登录后的个人同步（账号信息、收藏）只在官方地址或你同意转发后才进行。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (state.loggedIn && !state.consent) {
        Text(
            "你已经登录，但个人同步现在是暂停的：要同步收藏，可以切回官方地址（需要能直连），或在下面同意转发。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
    // 同意转发登录凭据：被别的应用的悬浮窗盖住时不接收点击。
    BlockObscuredTouches()
    ToggleRow(
        label = "同意把登录凭据发给这个地址",
        description = "打开后账号信息和收藏同步也经它转发。只在你信任这个服务、并且它会转发登录凭据时打开。",
        checked = state.consent,
        enabled = true,
        onCheckedChange = onConsentChange,
    )
}
