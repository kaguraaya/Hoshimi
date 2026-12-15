package com.acgcompass.app

import coil.annotation.ExperimentalCoilApi
import coil.disk.DiskCache
import coil.intercept.Interceptor
import coil.request.ErrorResult
import coil.request.ImageResult
import coil.request.SuccessResult
import coil.size.Dimension
import coil.size.Size
import com.acgcompass.core.network.bangumiCoverForWidth
import com.acgcompass.core.network.bangumiImageOnHost
import com.acgcompass.core.network.isBangumiImage
import com.acgcompass.core.network.otherBangumiImageHost
import com.acgcompass.core.network.requiredCoverWidth
import java.io.IOException
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Bangumi 图片按现在的网络取（其它平台的图片原样交给下一步）：
 * - 作品资料里存的地址取决于当时走的是官方 API 还是社区反代；先换到当前 API 对应的图床（[imageHost]），
 *   免得详情页（重新取过条目）能显示、列表（用的旧地址）却打不开。
 * - 列表里的小封面取图床的缩小版（几十 KB），不再每张都拉几百 KB 的原图；需要的宽度超过 800 像素时用原图；
 *   原图已经在磁盘缓存里时直接用原图。
 * - 依次尝试：缩小版 → 当前图床的原图 → 另一家图床的原图 → 存下来的原地址，前一个失败或等太久才试下一个。
 *   读不到当前 API 地址时也会试到另一家图床，不会一直卡在打不开的地址上。
 * - 全部没取到时调用 [onAllFailed]（由后台按作品刷新一次条目资料，换成当前能用的地址）。
 *   还没取到就离开页面造成的取消不算。
 */
class BangumiCoverSizeInterceptor(
    private val diskCache: () -> DiskCache?,
    private val imageHost: suspend () -> String?,
    private val onAllFailed: (storedUrl: String) -> Unit = {},
    private val attemptTimeoutMillis: (index: Int, last: Boolean) -> Long = ::defaultAttemptTimeout,
) : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val stored = (chain.request.data as? String)?.takeIf(::isBangumiImage)
        val candidates = stored?.let { candidateUrls(it, chain.size) }.orEmpty()
        return when {
            stored == null -> chain.proceed(chain.request)
            candidates.size == 1 -> chain.proceed(withData(chain, candidates.single(), stored))
            else -> tryInOrder(chain, stored, candidates)
        }
    }

    private suspend fun tryInOrder(chain: Interceptor.Chain, stored: String, candidates: List<String>): ImageResult {
        var failure: ImageResult? = null
        for ((index, url) in candidates.withIndex()) {
            val limit = attemptTimeoutMillis(index, index == candidates.lastIndex)
            val result = withTimeoutOrNull(limit) { chain.proceed(withData(chain, url, stored)) }
            if (result is SuccessResult) return result
            if (result != null) failure = result
        }
        onAllFailed(stored)
        return failure ?: ErrorResult(
            drawable = null,
            request = chain.request,
            throwable = IOException("cover addresses did not respond in time"),
        )
    }

    private fun withData(chain: Interceptor.Chain, url: String, stored: String) =
        if (url == stored) chain.request else chain.request.newBuilder().data(url).build()

    /** 按顺序要尝试的地址；已经下载过的图优先，不再多下一份。 */
    private suspend fun candidateUrls(stored: String, size: Size): List<String> {
        val preferred = bangumiImageOnHost(stored, imageHost()) ?: stored
        val other = otherBangumiImageHost(preferred)?.let { bangumiImageOnHost(preferred, it) }
        val cached = listOfNotNull(preferred, other, stored).firstOrNull(::isCached)
        if (cached != null) return listOf(cached)
        val width = (size.width as? Dimension.Pixels)?.px
        val height = (size.height as? Dimension.Pixels)?.px
        val resized = width?.let { bangumiCoverForWidth(preferred, requiredCoverWidth(it, height)) }
        return listOfNotNull(resized, preferred, other, stored).distinct()
    }

    @OptIn(ExperimentalCoilApi::class)
    private fun isCached(url: String): Boolean = diskCache()?.openSnapshot(url)?.use { true } == true

    companion object {
        /** 第一个地址最多等 8 秒，中间的 12 秒，最后一个 20 秒；网络正常时几百毫秒就回来，碰不到这些上限。 */
        fun defaultAttemptTimeout(index: Int, last: Boolean): Long = when {
            last -> LAST_ATTEMPT_MILLIS
            index == 0 -> FIRST_ATTEMPT_MILLIS
            else -> OTHER_ATTEMPT_MILLIS
        }

        private const val FIRST_ATTEMPT_MILLIS = 8_000L
        private const val OTHER_ATTEMPT_MILLIS = 12_000L
        private const val LAST_ATTEMPT_MILLIS = 20_000L
    }
}
