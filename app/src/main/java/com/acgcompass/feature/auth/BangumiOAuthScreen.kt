package com.acgcompass.feature.auth

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.acgcompass.core.common.runCatchingCancellable
import com.acgcompass.core.network.NetworkOutcome
import com.acgcompass.core.ui.AcgTopBarHeight
import com.acgcompass.core.ui.BlockObscuredTouches
import com.acgcompass.core.ui.topBarScrim
import com.acgcompass.core.ui.transparentTopBarColors

/**
 * Bangumi OAuth2 授权登录页。
 *
 * 用内嵌 [WebView] 加载 Bangumi 授权 URL，用户登录授权后 Bangumi 302 跳转到自定义 scheme 回调
 * （[com.acgcompass.core.network.NetworkConstants.BANGUMI_OAUTH_REDIRECT_URI]）。本页在
 * [WebViewClient.shouldOverrideUrlLoading] 拦截该回调（不放行加载未知 scheme），交
 * [BangumiOAuthViewModel.onRedirect] 解析授权码并换取 token。成功后自动返回上一页。
 *
 * 选用 WebView 内拦截而非系统 deep-link：自包含、无需 Manifest 注册，且规避浏览器无法回跳应用的故障。
 */
@Composable
fun BangumiOAuthRoute(onBack: () -> Unit, viewModel: BangumiOAuthViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(state) {
        // 登录成功：凭据已落盘，自动返回设置页。
        if (state is BangumiOAuthUiState.Success) onBack()
    }

    BangumiOAuthScreen(
        state = state,
        onBack = onBack,
        onRetry = viewModel::start,
        page = OAuthPageCallbacks(
            isRedirect = viewModel::isRedirect,
            isAllowedNavigation = viewModel::isAllowedNavigation,
            onBlockedNavigation = viewModel::onBlockedNavigation,
            onRedirect = viewModel::onRedirect,
            onPageRequest = viewModel::onPageRequest,
            onPageResult = viewModel::onPageResult,
        ),
    )
}

/**
 * 应用内浏览器里的登录页要用的回调：拦截回跳地址、限制可去的页面、记录页面请求和加载结果；
 * 网页进程崩溃后由 [onRendererGone] 重新打开登录页。
 */
internal data class OAuthPageCallbacks(
    val isRedirect: (String) -> Boolean,
    val isAllowedNavigation: (String) -> Boolean,
    val onBlockedNavigation: () -> Unit,
    val onRedirect: (String) -> Unit,
    val onPageRequest: (String) -> Unit,
    val onPageResult: (String, NetworkOutcome, Int?) -> Unit,
    val onRendererGone: () -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BangumiOAuthScreen(
    state: BangumiOAuthUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    page: OAuthPageCallbacks,
) {
    // 登录页上输账号密码、点「允许」：被别的应用的悬浮窗盖住时不接收点击。
    BlockObscuredTouches()
    Scaffold(
        topBar = {
            TopAppBar(
                modifier = Modifier.topBarScrim(),
                colors = transparentTopBarColors(),
                expandedHeight = AcgTopBarHeight,
                title = { Text("用 Bangumi 登录") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.Center,
        ) {
            when (state) {
                is BangumiOAuthUiState.Loading ->
                    StatusColumn(text = "正在准备授权…", showProgress = true)

                is BangumiOAuthUiState.Exchanging ->
                    StatusColumn(text = "正在登录并保存凭据…", showProgress = true)

                is BangumiOAuthUiState.Success ->
                    StatusColumn(text = "登录成功", showProgress = false)

                is BangumiOAuthUiState.Error ->
                    ErrorColumn(
                        message = state.message,
                        retryable = state.retryable,
                        officialUrl = state.officialUrl,
                        onRetry = onRetry,
                        onBack = onBack,
                    )

                // 换账号会生成新的授权地址：按地址重建浏览器，旧的随之销毁。
                is BangumiOAuthUiState.Authorizing -> key(state.authorizeUrl) {
                    OAuthWebView(
                        authorizeUrl = state.authorizeUrl,
                        page = page,
                        onSwitchAccount = onRetry,
                        onSkipLogin = onBack,
                    )
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun OAuthWebView(
    authorizeUrl: String,
    page: OAuthPageCallbacks,
    onSwitchAccount: () -> Unit,
    onSkipLogin: () -> Unit,
    onReload: () -> Unit = onSwitchAccount,
) {
    var webView by remember { mutableStateOf<WebView?>(null) }
    // 主页面加载失败的原因；非空时盖一层说明，给出「重试」和「先不登录」。
    var pageError by remember { mutableStateOf<String?>(null) }
    // 自动重试时的一行提示。
    var pageNotice by remember { mutableStateOf<String?>(null) }
    // 过了几秒登录页还没出来：提示可以等、刷新或换网络。
    var pageSlow by remember { mutableStateOf(false) }
    val client = remember(authorizeUrl) {
        OAuthLoginPageClient(
            authorizeUrl = authorizeUrl,
            page = page.copy(
                // 网页进程没了：旧浏览器已经拆掉，不再碰它；重新生成授权地址，页面随之换一个新浏览器。
                onRendererGone = {
                    webView = null
                    onReload()
                },
            ),
            onError = { pageError = it },
            onNotice = { pageNotice = it },
            onSlow = { pageSlow = it },
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            client.dispose()
            webView?.releaseLoginPage()
            webView = null
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SwitchAccountButton(onSwitchAccount)
        pageNotice?.let { LoginPageNotice(it) }

        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    WebView(context).apply {
                        webView = this
                        filterTouchesWhenObscured = true
                        configureForLogin()
                        webViewClient = client
                        client.open(this)
                    }
                },
            )
            if (pageSlow && pageError == null) {
                SlowLoginHint(
                    onRefresh = { webView?.let { client.open(it, byUser = true) } },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
            pageError?.let { message ->
                LoginPageError(
                    message = message,
                    onRetry = { webView?.let { client.open(it, byUser = true) } ?: onSwitchAccount() },
                    onSkipLogin = onSkipLogin,
                )
            }
        }
    }
}

/** 离开登录页时停掉并销毁浏览器，不留下登录页的历史。 */
private fun WebView.releaseLoginPage() {
    stopLoading()
    webViewClient = WebViewClient()
    loadUrl("about:blank")
    clearHistory()
    removeAllViews()
    destroy()
}

/** 清掉登录页的 Cookie 和网页存储，重新打开授权页，用来换一个 Bangumi 账号登录。 */
@Composable
private fun SwitchAccountButton(onSwitchAccount: () -> Unit) {
    FilledTonalButton(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        onClick = {
            WebStorage.getInstance().deleteAllData()
            CookieManager.getInstance().removeAllCookies {
                CookieManager.getInstance().flush()
                onSwitchAccount()
            }
        },
    ) {
        Text("切换账号")
    }
}

/** 自动重试时顶部的一行提示。 */
@Composable
private fun LoginPageNotice(notice: String) {
    Text(
        text = notice,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

/** 登录页迟迟没出来时盖在底部的提示：可以等、刷新或换网络。 */
@Composable
private fun SlowLoginHint(onRefresh: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth().padding(12.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 2.dp,
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(LOGIN_PAGE_SLOW_TEXT, style = MaterialTheme.typography.bodyMedium)
            FilledTonalButton(onClick = onRefresh) { Text("刷新") }
        }
    }
}

/** 登录页打不开时的说明：哪里连不上、不登录也能用什么、以后怎么再登录。 */
@Composable
private fun LoginPageError(message: String, onRetry: () -> Unit, onSkipLogin: () -> Unit) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        ) {
            Text(text = message, textAlign = TextAlign.Center)
            Button(onClick = onRetry) { Text("重试") }
            FilledTonalButton(onClick = onSkipLogin) { Text("先不登录") }
        }
    }
}

@Composable
private fun StatusColumn(text: String, showProgress: Boolean) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (showProgress) CircularProgressIndicator()
        Text(text)
    }
}

@Composable
private fun ErrorColumn(
    message: String,
    retryable: Boolean,
    officialUrl: String?,
    onRetry: () -> Unit,
    onBack: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val clipboard = LocalClipboardManager.current
    val openOfficialUrl: () -> Unit = {
        officialUrl?.let { url ->
            runCatchingCancellable { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        }
    }
    Column(
        modifier = Modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(text = message, textAlign = TextAlign.Center)
        if (!officialUrl.isNullOrBlank()) {
            FilledTonalButton(onClick = {
                clipboard.setText(AnnotatedString(officialUrl))
            }) { Text("复制官方链接") }
            FilledTonalButton(onClick = openOfficialUrl) { Text("外部浏览器打开") }
            FilledTonalButton(onClick = onBack) { Text("改用手动 Token") }
        }
        if (retryable) {
            Button(onClick = onRetry) { Text("重试") }
        }
        FilledTonalButton(onClick = onBack) { Text("返回设置") }
    }
}
