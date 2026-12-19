package com.acgcompass.data.credential

import android.webkit.CookieManager
import android.webkit.WebStorage
import com.acgcompass.core.common.DispatcherProvider
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 登录页（应用内网页）留下的网站会话：Cookie 和网页存储。
 *
 * 只清令牌的话，下次点「登录」时网页仍以上一个账号的网站身份打开授权页，
 * 换人用手机时点一下授权就会拿到上一个人的令牌。所以「清除授权」「清除本地数据」都要连这里一起清。
 */
interface WebLoginSession {
    /** 清掉 Cookie 和网页存储。系统网页组件不可用时没有可清的东西，直接返回。 */
    suspend fun clear()
}

@Singleton
class AndroidWebLoginSession @Inject constructor(
    private val dispatchers: DispatcherProvider,
) : WebLoginSession {

    @Suppress("TooGenericExceptionCaught", "SwallowedException") // 网页组件缺失或正在更新时没有会话可清
    override suspend fun clear() {
        withContext(dispatchers.main) {
            try {
                WebStorage.getInstance().deleteAllData()
                val cookies = CookieManager.getInstance()
                withTimeoutOrNull(CLEAR_TIMEOUT_MS) {
                    suspendCancellableCoroutine { cont ->
                        cookies.removeAllCookies { if (cont.isActive) cont.resume(Unit) }
                    }
                }
                cookies.flush()
            } catch (e: CancellationException) {
                throw e
            } catch (e: RuntimeException) {
                Unit
            }
        }
    }

    private companion object {
        /** 清 Cookie 的回调正常几十毫秒内回来；超过这个时间不再等，避免卡住清除操作。 */
        const val CLEAR_TIMEOUT_MS = 3_000L
    }
}
