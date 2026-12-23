package com.acgcompass.feature.auth

import android.annotation.SuppressLint
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.acgcompass.core.network.NetworkOutcome
import com.acgcompass.core.network.outcomeOf

/** 登录页的浏览器设置：只开登录需要的能力，不读本地文件，不开多窗口，不接受第三方 Cookie。 */
@SuppressLint("SetJavaScriptEnabled")
internal fun WebView.configureForLogin() {
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.javaScriptCanOpenWindowsAutomatically = false
    settings.setSupportMultipleWindows(false)
    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
    settings.safeBrowsingEnabled = true
    CookieManager.getInstance().apply {
        setAcceptCookie(true)
        setAcceptThirdPartyCookies(this@configureForLogin, false)
    }
}

/** 登录页主页面加载失败后的处理方式。 */
internal enum class LoginLoadDecision { RETRY, SHOW_ERROR }

/**
 * 登录页主页面打不开时怎么办：页面还一次都没显示出来、又是连接类失败（超时、连不上、找不到域名、读写中断），
 * 先自动重试一次——跨境线路上第一次建连失败、紧接着再试就通的情况很常见；其余情况直接显示说明。
 */
internal class LoginLoadPolicy(private val maxAutoRetries: Int = MAX_AUTO_RETRIES) {
    private var retriesUsed = 0

    fun onFailure(outcome: NetworkOutcome, contentShown: Boolean): LoginLoadDecision =
        if (!contentShown && outcome in RETRYABLE_OUTCOMES && retriesUsed < maxAutoRetries) {
            retriesUsed++
            LoginLoadDecision.RETRY
        } else {
            LoginLoadDecision.SHOW_ERROR
        }

    /** 用户自己点了「重试」：重新给一次自动重试的机会。 */
    fun reset() {
        retriesUsed = 0
    }

    private companion object {
        const val MAX_AUTO_RETRIES = 1
        val RETRYABLE_OUTCOMES = setOf(
            NetworkOutcome.TIMEOUT,
            NetworkOutcome.CONNECT_FAILED,
            NetworkOutcome.DNS_FAILED,
            NetworkOutcome.OTHER_IO,
        )
    }
}

/** 登录页这一次打开的进度：第几次尝试、页面显示出来没有、失败了没有；离开页面后旧的定时检查都作废。 */
private class LoginAttempts {
    private var generation = 0
    private var disposed = false
    var contentShown = false
    var failed = false

    val active: Boolean get() = !disposed

    /** 开始新的一次尝试，返回它的编号。 */
    fun begin(): Int {
        contentShown = false
        failed = false
        return ++generation
    }

    /** 让之前排好的定时检查作废，返回新的编号。 */
    fun invalidate(): Int = ++generation

    fun isCurrent(attempt: Int): Boolean = !disposed && attempt == generation

    /** 这次尝试还在等页面出来（没显示、也没报错）。 */
    fun stillWaiting(attempt: Int): Boolean = isCurrent(attempt) && !contentShown && !failed

    fun dispose() {
        disposed = true
        generation++
    }
}

/** 排在浏览器上、还没执行的定时检查。离开页面时全部撤掉，不让它们在最长 30 秒里还拉着这个浏览器。 */
private class ScheduledChecks {
    private val pending = mutableListOf<Pair<WebView, Runnable>>()

    val size: Int get() = pending.size

    fun post(view: WebView, delayMillis: Long, block: () -> Unit) {
        lateinit var task: Runnable
        task = Runnable {
            pending.remove(view to task)
            block()
        }
        pending += view to task
        view.postDelayed(task, delayMillis)
    }

    fun cancelAll() {
        pending.forEach { (view, task) -> view.removeCallbacks(task) }
        pending.clear()
    }
}

/**
 * 登录页的 WebViewClient：拦截回跳地址、挡住登录以外的页面；每个请求只记录不拦截。
 * 主页面打不开（连接失败、超时、5xx，或者 30 秒内什么都没显示出来）时按 [LoginLoadPolicy] 自动重试一次，
 * 还不行就交给 [onError] 显示说明；浏览器自带的错误页始终被说明层盖住。
 */
@Suppress("TooManyFunctions") // 每个 WebViewClient 回调各一个函数
internal class OAuthLoginPageClient(
    private val authorizeUrl: String,
    private val page: OAuthPageCallbacks,
    private val onError: (String?) -> Unit,
    private val onNotice: (String?) -> Unit,
    private val onSlow: (Boolean) -> Unit = {},
    private val policy: LoginLoadPolicy = LoginLoadPolicy(),
) : WebViewClient() {
    private val attempts = LoginAttempts()
    private val checks = ScheduledChecks()

    /** 打开授权入口（第一次进入，或用户点了「重试」）。 */
    fun open(view: WebView, byUser: Boolean = false) {
        if (byUser) {
            policy.reset()
            onError(null)
            onNotice(null)
        }
        startAttempt(view)
    }

    /** 离开登录页：之前排好的定时检查全部作废，并从浏览器上撤掉。 */
    fun dispose() {
        attempts.dispose()
        checks.cancelAll()
    }

    /** 当前还排着的定时检查数。 */
    internal val pendingChecks: Int get() = checks.size

    private fun startAttempt(view: WebView) {
        if (!attempts.active) return
        val attempt = attempts.begin()
        view.loadUrl(authorizeUrl)
        // 过一会儿还什么都没显示出来，先告诉用户可以等、刷新或换网络，不用干等到超时。
        checks.post(view, SLOW_HINT_MILLIS) { if (attempts.stillWaiting(attempt)) onSlow(true) }
        checks.post(view, WATCHDOG_SECONDS * MILLIS_PER_SECOND) {
            if (attempts.stillWaiting(attempt)) {
                view.stopLoading()
                handleFailure(view, authorizeUrl, NetworkOutcome.TIMEOUT, "超过 $WATCHDOG_SECONDS 秒没有打开", null)
            }
        }
    }

    private fun handleFailure(view: WebView, url: String, outcome: NetworkOutcome, reason: String, httpCode: Int?) {
        attempts.failed = true
        onSlow(false)
        page.onPageResult(url, outcome, httpCode)
        when (policy.onFailure(outcome, attempts.contentShown)) {
            LoginLoadDecision.RETRY -> {
                onNotice("第一次没连上登录服务，正在自动重试…")
                val attempt = attempts.invalidate()
                checks.post(view, RETRY_DELAY_MS) { if (attempts.isCurrent(attempt)) startAttempt(view) }
            }
            LoginLoadDecision.SHOW_ERROR -> {
                onNotice(null)
                onError(loginPageErrorText(Uri.parse(url).host, reason))
            }
        }
    }

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        val url = request?.url?.toString()
        return when {
            request?.isForMainFrame == false -> false
            url == null -> true
            page.isRedirect(url) -> {
                page.onRedirect(url)
                true
            }
            !page.isAllowedNavigation(url) -> {
                page.onBlockedNavigation()
                true
            }
            else -> false
        }
    }

    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
        request?.url?.toString()?.let(page.onPageRequest)
        return null
    }

    override fun onPageCommitVisible(view: WebView?, url: String?) {
        if (!attempts.failed && url != null && url != BLANK_PAGE) {
            attempts.contentShown = true
            onNotice(null)
            onSlow(false)
        }
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        if (!attempts.failed && url != null && url != BLANK_PAGE) {
            page.onPageResult(url, NetworkOutcome.SUCCESS, null)
        }
    }

    override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
        if (view == null || request?.isForMainFrame != true || !attempts.active) return
        val outcome = webErrorOutcome(error?.errorCode)
        handleFailure(view, request.url.toString(), outcome, outcome.label, null)
    }

    override fun onReceivedHttpError(
        view: WebView?,
        request: WebResourceRequest?,
        errorResponse: WebResourceResponse?,
    ) {
        val code = errorResponse?.statusCode ?: return
        if (view == null || request?.isForMainFrame != true || !attempts.active) return
        if (code >= HTTP_SERVER_ERROR) {
            handleFailure(view, request.url.toString(), outcomeOf(code), "服务器出错（HTTP $code）", code)
        }
    }

    /**
     * 登录页的网页进程崩溃或被系统回收。不处理的话整个应用会跟着退出；这里认下、拆掉这个已经不能用的浏览器，
     * 交给页面重新打开登录页。
     */
    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
        dispose()
        onSlow(false)
        view?.let { dead ->
            (dead.parent as? ViewGroup)?.removeView(dead)
            dead.destroy()
        }
        page.onRendererGone()
        return true
    }

    private companion object {
        /** 这么久主页面什么都没显示出来，就当超时（登录页平时几秒内打开，第一次经中转取页面也很少超过十秒）。 */
        const val WATCHDOG_SECONDS = 30L
        const val MILLIS_PER_SECOND = 1_000L
        const val RETRY_DELAY_MS = 1_500L
        const val SLOW_HINT_MILLIS = 8_000L
        const val BLANK_PAGE = "about:blank"
    }
}

internal fun loginPageErrorText(host: String?, reason: String): String = "登录页打不开（${host ?: "登录服务"}：$reason）。\n" +
    "可能是现在的网络连不上登录中转服务或 bgm.tv。中转服务正常情况下一直可用，偶尔会长时间连不上：" +
    "可以等一会儿再点重试，或者换成移动数据试试。\n" +
    "不登录也能搜索、评分、生成口味画像和看推荐；以后可以在「设置 → 数据源 → Bangumi」里再登录，也可以手动填 Token。"

/** 登录页过了几秒还没出来时的提示。 */
internal const val LOGIN_PAGE_SLOW_TEXT: String =
    "登录页还没打开。登录中转服务正常情况下一直可用，偶尔会长时间连不上：可以再等一会儿、点「刷新」，或者换成移动数据再试。"

internal fun webErrorOutcome(errorCode: Int?): NetworkOutcome = when (errorCode) {
    WebViewClient.ERROR_HOST_LOOKUP -> NetworkOutcome.DNS_FAILED
    WebViewClient.ERROR_CONNECT -> NetworkOutcome.CONNECT_FAILED
    WebViewClient.ERROR_TIMEOUT -> NetworkOutcome.TIMEOUT
    WebViewClient.ERROR_FAILED_SSL_HANDSHAKE -> NetworkOutcome.TLS_FAILED
    else -> NetworkOutcome.OTHER_IO
}

private const val HTTP_SERVER_ERROR = 500
