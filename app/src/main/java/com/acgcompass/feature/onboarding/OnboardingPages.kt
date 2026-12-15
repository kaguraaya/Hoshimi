package com.acgcompass.feature.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Login
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.acgcompass.core.designsystem.FlatCard
import com.acgcompass.core.designsystem.FlatTextField
import com.acgcompass.core.designsystem.IconWell
import com.acgcompass.core.designsystem.NavRow
import com.acgcompass.core.designsystem.OptionList
import com.acgcompass.core.designsystem.RowGroup
import com.acgcompass.core.designsystem.RowGroupDivider
import com.acgcompass.feature.settings.AiProviderOption
import com.acgcompass.feature.settings.BANGUMI_RELAY_DESCRIPTION
import com.acgcompass.feature.settings.KeyLink
import com.acgcompass.feature.settings.KeyLinkButton
import com.acgcompass.feature.settings.SettingsDocLinks

/** 第 1 页：Hoshimi 是什么、数据放在哪、资料从哪来。 */
@Composable
internal fun WelcomePage(state: OnboardingUiState) {
    OnboardingPageHeader(OnboardingPage.WELCOME, state.title, state.subtitle)
    RowGroup {
        state.highlights.forEachIndexed { index, highlight ->
            if (index > 0) RowGroupDivider()
            NavRow(
                title = highlight.title,
                supporting = highlight.description,
                onClick = null,
                leading = { IconWell(highlight.icon.vector()) },
                trailing = null,
            )
        }
    }
    OnboardingNote("接下来几步帮你把网络、登录和 AI 先设好；每一步都能以后在「我的 → 设置」里改。")
}

/** 第 2 页：Bangumi 资料走社区 API，一键登录走登录中转服务。 */
@Composable
internal fun NetworkPage(setup: OnboardingSetup, relayConfigured: Boolean, onChange: (OnboardingSetup) -> Unit) {
    OnboardingPageHeader(
        OnboardingPage.NETWORK,
        "网络",
        "正常的国内网络连不上 Bangumi 官方 API，所以作品资料、搜索和 Staff 需要经社区 API（第三方反代）获取。",
    )
    FlatCard(title = "Bangumi 资料", icon = Icons.Outlined.Public) {
        OnboardingCheckRow(
            label = "使用社区 API（推荐）",
            description = "经 bgmapi.anibt.net 获取公开资料。不勾选就直连官方地址，在普通网络环境里很可能连不上 Bangumi 服务。",
            checked = setup.useCommunityProxy,
            onCheckedChange = { onChange(setup.copy(useCommunityProxy = it)) },
        )
        OnboardingNote(
            "你的登录凭据不会发给社区 API（实测它也不会转发登录信息），所以登录后的收藏同步要在能直连官方地址的网络里进行；" +
                "搜索、评分、口味画像和推荐都不受影响。",
        )
    }
    if (relayConfigured) {
        FlatCard(title = "一键登录", icon = Icons.Outlined.Route) {
            OnboardingCheckRow(
                label = "经登录中转服务登录（推荐）",
                description = BANGUMI_RELAY_DESCRIPTION,
                checked = setup.oauthViaRelay,
                onCheckedChange = { onChange(setup.copy(oauthViaRelay = it)) },
            )
        }
    }
    OnboardingNote("这些以后都能在「设置 → 数据源 → Bangumi」改；「设置 → 网络状况」能看到资料、短评、登录分别连不连得上。")
}

/** 第 3 页（可选）：一键登录，或者手动填 Token。 */
@Composable
internal fun LoginPage(setup: OnboardingSetup, status: OnboardingLoginStatus, actions: OnboardingActions) {
    OnboardingPageHeader(
        OnboardingPage.LOGIN,
        "登录 Bangumi",
        "不登录也能搜索、评分、生成口味画像和看推荐。登录后可以把你在 Bangumi 上的收藏和评分导进来（收藏同步需要能直连官方地址）。",
    )
    if (status.loggedIn) {
        FlatCard(title = "已经登录 Bangumi", icon = Icons.Outlined.CheckCircle) {
            OnboardingNote("登录凭据已经存在这台设备的加密存储里。想换账号可以在设置里重新登录。")
        }
    }
    if (status.relayConfigured) {
        FlatCard(title = "一键登录", icon = Icons.AutoMirrored.Outlined.Login) {
            if (setup.oauthViaRelay) {
                OnboardingNote(
                    "在应用里打开 Bangumi 的登录页，登录并授权后自动回来。登录页由中转服务从 bgm.tv 取回，第一次打开可能要多等几秒；" +
                        "长时间打不开可以刷新、过一会儿再试，或者换成移动数据。",
                )
                Button(onClick = actions.onOpenLogin, modifier = Modifier.fillMaxWidth()) {
                    Text(if (status.loggedIn) "重新登录" else "用 Bangumi 登录")
                }
            } else {
                OnboardingNote("上一步没有勾选「经登录中转服务登录」，一键登录用不了；可以用下面的手动 Token，或回上一步勾选。")
            }
        }
    }
    ManualTokenCard(setup, actions)
}

@Composable
private fun ManualTokenCard(setup: OnboardingSetup, actions: OnboardingActions) {
    var reveal by rememberSaveable { mutableStateOf(false) }
    FlatCard(title = "手动填 Access Token", icon = Icons.Outlined.Key) {
        OnboardingNote("在 Bangumi 生成一个个人令牌粘贴到这里，有效期比一键登录长。")
        FlatTextField(
            value = setup.bangumiToken,
            onValueChange = { actions.onChange(setup.copy(bangumiToken = it)) },
            label = { Text("Access Token（可选）") },
            singleLine = true,
            visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        TextButton(onClick = { reveal = !reveal }) { Text(if (reveal) "隐藏" else "显示我输入的内容") }
        KeyLinkButton(
            link = KeyLink(
                url = SettingsDocLinks.BANGUMI_TOKEN,
                label = "去 Bangumi 生成 Access Token",
                note = "这个页面在 next.bgm.tv，国内常见网络通常打不开，需要能访问它的网络环境。先登录，登录后会跳到生成页面。",
            ),
            onOpen = actions.onOpenUrl,
        )
    }
}

/** 第 4 页（可选，建议）：选 AI 服务商并填 API Key。 */
@Composable
internal fun AiPage(setup: OnboardingSetup, actions: OnboardingActions) {
    var reveal by rememberSaveable { mutableStateOf(false) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    OnboardingPageHeader(
        OnboardingPage.AI,
        "AI 增强（建议）",
        "建议填：AI 会把本地分不准的社区标签细分，口味画像和预计评分会更准，还能生成无剧透评价。" +
            "需要你自己的 API Key，会产生少量费用；不填也能用。",
    )
    FlatCard(title = "服务商", icon = Icons.Outlined.Lightbulb) {
        OptionList(
            options = AiProviderOption.entries,
            selected = setup.aiProvider,
            label = { it.displayName },
            onSelect = { actions.onChange(setup.withProvider(it)) },
        )
        setup.aiProvider.keyUrl?.let { url ->
            KeyLinkButton(
                link = KeyLink(url = url, label = "去 ${setup.aiProvider.displayName} 创建 API Key"),
                onOpen = actions.onOpenUrl,
            )
        }
    }
    FlatCard(title = "API Key", icon = Icons.Outlined.Key) {
        FlatTextField(
            value = setup.aiApiKey,
            onValueChange = { actions.onChange(setup.copy(aiApiKey = it)) },
            label = { Text("API Key（可选）") },
            singleLine = true,
            visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { reveal = !reveal }) { Text(if (reveal) "隐藏" else "显示我输入的内容") }
            TextButton(onClick = { advanced = !advanced }) { Text(if (advanced) "收起更多设置" else "更多设置") }
        }
        if (advanced) {
            FlatTextField(
                value = setup.aiBaseUrl,
                onValueChange = { actions.onChange(setup.copy(aiBaseUrl = it)) },
                label = { Text("接口地址") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            FlatTextField(
                value = setup.aiModel,
                onValueChange = { actions.onChange(setup.copy(aiModel = it)) },
                label = { Text("模型名") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        OnboardingNote("Key 只存在这台设备的加密存储里，只在请求你选的服务商时使用。")
    }
}

/** 第 5 页：补充评分的平台、这次的选择汇总、接下来做什么。 */
@Composable
internal fun FinishPage(setup: OnboardingSetup, status: OnboardingLoginStatus, onChange: (OnboardingSetup) -> Unit) {
    OnboardingPageHeader(OnboardingPage.FINISH, "差不多了", "再选一下用哪些平台补充评分，就可以开始了。")
    FlatCard(title = "补充评分的平台", icon = Icons.Outlined.StarOutline) {
        OnboardingCheckRow("AniList", "补充评分和放送时间，不用填 Key。", setup.anilistEnabled) {
            onChange(setup.copy(anilistEnabled = it))
        }
        OnboardingCheckRow("Tenrai（MAL 评分）", "补充 MyAnimeList 的评分，不用填 Key。", setup.tenraiEnabled) {
            onChange(setup.copy(tenraiEnabled = it))
        }
        OnboardingCheckRow("VNDB", "视觉小说的资料和评分，不用填 Key。", setup.vndbEnabled) {
            onChange(setup.copy(vndbEnabled = it))
        }
    }
    FlatCard(title = "你的设置", icon = Icons.Outlined.Tune) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OnboardingSummaryRow("Bangumi 资料", if (setup.useCommunityProxy) "社区 API" else "官方地址")
            if (status.relayConfigured) {
                OnboardingSummaryRow("一键登录", if (setup.oauthViaRelay) "经登录中转服务" else "不用")
            }
            OnboardingSummaryRow(
                "Bangumi 登录",
                when {
                    status.loggedIn -> "已登录"
                    setup.bangumiToken.isNotBlank() -> "用手动 Token"
                    else -> "还没登录"
                },
            )
            OnboardingSummaryRow(
                "AI",
                if (setup.aiApiKey.isNotBlank()) setup.aiProvider.displayName else "没填（以后可以在设置里填）",
            )
        }
    }
    FlatCard(title = "接下来", icon = Icons.Outlined.Settings) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            OnboardingNote(
                "首页有一张新手任务卡：先评几部看过的动画，再去「我的 → 口味画像」看看。" +
                    "所有设置都在「我的 → 设置」里，随时可以改。",
            )
        }
    }
}
