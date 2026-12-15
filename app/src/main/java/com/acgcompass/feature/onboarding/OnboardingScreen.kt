package com.acgcompass.feature.onboarding

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.acgcompass.core.common.runCatchingCancellable
import com.acgcompass.core.designsystem.AcgCompassTheme

/** 引导页上的操作。 */
data class OnboardingActions(
    val onChange: (OnboardingSetup) -> Unit = {},
    val onShowPage: (OnboardingPage) -> Unit = {},
    val onOpenLogin: () -> Unit = {},
    val onOpenUrl: (String) -> Unit = {},
    val onFinish: () -> Unit = {},
)

/** 登录相关的现状：构建里有没有登录中转服务、现在有没有登录。 */
data class OnboardingLoginStatus(val relayConfigured: Boolean, val loggedIn: Boolean)

/**
 * 首启引导路由入口：选择放在 [OnboardingViewModel] 里，从引导打开一键登录（[onOpenBangumiLogin]）再回来不会丢；
 * 完成时全部保存好才回调 [onFinished] 离开引导页。
 */
@Composable
fun OnboardingRoute(
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenBangumiLogin: () -> Unit = {},
    viewModel: OnboardingViewModel = hiltViewModel(),
) {
    val setup by viewModel.setup.collectAsStateWithLifecycle()
    val page by viewModel.page.collectAsStateWithLifecycle()
    val loggedIn by viewModel.bangumiLoggedIn.collectAsStateWithLifecycle()
    val uriHandler = LocalUriHandler.current
    OnboardingScreen(
        state = OnboardingUiState.DEFAULT,
        form = OnboardingForm(
            setup = setup,
            page = page,
            status = OnboardingLoginStatus(relayConfigured = viewModel.relayConfigured, loggedIn = loggedIn),
        ),
        actions = OnboardingActions(
            onChange = { updated -> viewModel.update { updated } },
            onShowPage = viewModel::showPage,
            onOpenLogin = { viewModel.openBangumiLogin(onOpenBangumiLogin) },
            onOpenUrl = { url -> runCatchingCancellable { uriHandler.openUri(url) } },
            onFinish = { viewModel.onOnboardingComplete(onPersisted = onFinished) },
        ),
        modifier = modifier,
    )
}

/** 引导当前的内容：这次的选择、在第几页、登录现状。 */
data class OnboardingForm(val setup: OnboardingSetup, val page: OnboardingPage, val status: OnboardingLoginStatus)

/**
 * 无状态的引导界面：顶部分段进度和「跳过」，中间是当前页，底部「上一步 / 下一步」，最后一页是「开始使用」。
 * 内容来自参数，便于预览和界面测试。
 */
@Composable
fun OnboardingScreen(
    state: OnboardingUiState,
    form: OnboardingForm,
    actions: OnboardingActions,
    modifier: Modifier = Modifier,
) {
    var confirmOfficial by remember { mutableStateOf(false) }
    val page = form.page
    fun next() {
        when {
            page == OnboardingPage.NETWORK && !form.setup.useCommunityProxy -> confirmOfficial = true
            page == OnboardingPage.entries.last() -> actions.onFinish()
            else -> actions.onShowPage(page.next())
        }
    }

    Scaffold(modifier = modifier.fillMaxSize()) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding).padding(horizontal = 20.dp)) {
            OnboardingTopRow(page = page, onSkip = { actions.onShowPage(page.next()) })
            Crossfade(
                targetState = page,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                label = "onboarding-page",
            ) { shown ->
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    OnboardingPageContent(shown, state, form, actions)
                }
            }
            OnboardingBottomBar(
                page = page,
                confirmLabel = state.confirmLabel,
                onBack = { actions.onShowPage(OnboardingPage.entries[page.ordinal - 1]) },
                onNext = ::next,
            )
        }
    }

    if (confirmOfficial) {
        OfficialApiDialog(
            onKeepOfficial = {
                confirmOfficial = false
                actions.onShowPage(page.next())
            },
            onUseCommunity = {
                confirmOfficial = false
                actions.onChange(form.setup.copy(useCommunityProxy = true))
            },
        )
    }
}

private fun OnboardingPage.next(): OnboardingPage = OnboardingPage.entries[
    (ordinal + 1).coerceAtMost(
        OnboardingPage.entries.lastIndex,
    ),
]

@Composable
private fun OnboardingTopRow(page: OnboardingPage, onSkip: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().height(48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OnboardingProgress(current = page, modifier = Modifier.weight(1f))
        if (page.optional) TextButton(onClick = onSkip) { Text("跳过") }
    }
}

@Composable
private fun OnboardingPageContent(
    page: OnboardingPage,
    state: OnboardingUiState,
    form: OnboardingForm,
    actions: OnboardingActions,
) {
    when (page) {
        OnboardingPage.WELCOME -> WelcomePage(state)
        OnboardingPage.NETWORK -> NetworkPage(form.setup, form.status.relayConfigured, actions.onChange)
        OnboardingPage.LOGIN -> LoginPage(form.setup, form.status, actions)
        OnboardingPage.AI -> AiPage(form.setup, actions)
        OnboardingPage.FINISH -> FinishPage(form.setup, form.status, actions.onChange)
    }
}

@Composable
private fun OnboardingBottomBar(page: OnboardingPage, confirmLabel: String, onBack: () -> Unit, onNext: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (page != OnboardingPage.WELCOME) {
            FilledTonalButton(onClick = onBack, modifier = Modifier.weight(1f).height(52.dp)) { Text("上一步") }
        }
        Button(onClick = onNext, modifier = Modifier.weight(1f).height(52.dp)) {
            Text(if (page == OnboardingPage.entries.last()) confirmLabel else "下一步")
        }
    }
}

/** 网络页没勾选社区 API 时先问一句。 */
@Composable
private fun OfficialApiDialog(onKeepOfficial: () -> Unit, onUseCommunity: () -> Unit) {
    AlertDialog(
        onDismissRequest = onUseCommunity,
        title = { Text("不使用社区 API？") },
        text = {
            Text(
                "不勾选的话会直连 Bangumi 官方地址。正常的国内网络连不上它，作品资料、搜索和 Staff 可能都加载不出来。" +
                    "如果你的网络能直连官方地址，可以继续。",
            )
        },
        confirmButton = { TextButton(onClick = onKeepOfficial) { Text("继续用官方地址") } },
        dismissButton = { TextButton(onClick = onUseCommunity) { Text("改用社区 API") } },
    )
}

@Preview(showBackground = true)
@Composable
private fun OnboardingScreenPreview() {
    AcgCompassTheme {
        OnboardingScreen(
            state = OnboardingUiState.DEFAULT,
            form = OnboardingForm(
                setup = OnboardingSetup(),
                page = OnboardingPage.NETWORK,
                status = OnboardingLoginStatus(relayConfigured = true, loggedIn = false),
            ),
            actions = OnboardingActions(),
        )
    }
}
