package com.acgcompass.app

import android.app.Application
import android.graphics.drawable.ColorDrawable
import androidx.test.core.app.ApplicationProvider
import coil.annotation.ExperimentalCoilApi
import coil.decode.DataSource
import coil.disk.DiskCache
import coil.intercept.Interceptor
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.request.ImageResult
import coil.request.SuccessResult
import coil.size.Size
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 封面地址的尝试顺序、等太久换下一个、全部没取到才交给后台刷新；两家图床共用一份磁盘缓存。 */
@OptIn(ExperimentalCoilApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BangumiCoverSizeInterceptorTest {
    private val official = "https://lain.bgm.tv/pic/cover/l/c4/ca/1_d2tF2.jpg"
    private val proxy = "https://bgmimg.anibt.net/pic/cover/l/c4/ca/1_d2tF2.jpg"
    private val proxyResized = "https://bgmimg.anibt.net/r/400/pic/cover/l/c4/ca/1_d2tF2.jpg"
    private val officialResized = "https://lain.bgm.tv/r/400/pic/cover/l/c4/ca/1_d2tF2.jpg"

    @get:Rule
    val temp = TemporaryFolder()

    /** 按地址决定结果：在 [succeed] 里的成功，在 [hang] 里的一直不返回，其余失败。 */
    private class FakeChain(
        override val request: ImageRequest,
        private val succeed: Set<String> = emptySet(),
        private val hang: Set<String> = emptySet(),
    ) : Interceptor.Chain {
        val tried = mutableListOf<String>()

        /** 每次请求用的磁盘缓存键（没指定时就是地址本身）。 */
        val keys = mutableListOf<String>()
        override val size: Size = Size(330, 495)
        override fun withSize(size: Size): Interceptor.Chain = this
        override fun withRequest(request: ImageRequest): Interceptor.Chain = this
        override suspend fun proceed(request: ImageRequest): ImageResult {
            val url = request.data.toString()
            tried += url
            keys += request.diskCacheKey ?: url
            if (url in hang) awaitCancellation()
            return if (url in succeed) {
                SuccessResult(ColorDrawable(), request, DataSource.NETWORK)
            } else {
                ErrorResult(null, request, IllegalStateException("unreachable"))
            }
        }
    }

    private fun chain(stored: String, succeed: Set<String> = emptySet(), hang: Set<String> = emptySet()) = FakeChain(
        ImageRequest.Builder(ApplicationProvider.getApplicationContext()).data(stored).build(),
        succeed,
        hang,
    )

    private fun interceptor(host: String?, failed: MutableList<String> = mutableListOf(), cache: DiskCache? = null) =
        BangumiCoverSizeInterceptor(
            diskCache = { cache },
            imageHost = { host },
            onAllFailed = { failed += it },
            attemptTimeoutMillis = { _, _ -> 200L },
        )

    /** 磁盘缓存里放好这些键对应的图。 */
    private fun cacheWith(vararg keys: String): DiskCache {
        val cache = DiskCache.Builder().directory(temp.newFolder()).maxSizeBytes(CACHE_BYTES).build()
        keys.forEach { key ->
            val editor = checkNotNull(cache.openEditor(key))
            cache.fileSystem.write(editor.metadata) { writeUtf8("") }
            cache.fileSystem.write(editor.data) { writeUtf8("image") }
            editor.commit()
        }
        return cache
    }

    @Test
    fun oldOfficialAddressesAreFetchedFromTheCurrentImageHost() = runBlocking {
        val chain = chain(official, succeed = setOf(proxyResized))
        val result = interceptor("bgmimg.anibt.net").intercept(chain)
        assertTrue(result is SuccessResult)
        assertEquals(listOf(proxyResized), chain.tried)
        // 存进缓存时用不含图床的键：换回官方 API 后直接命中。
        assertEquals(listOf(officialResized), chain.keys)
    }

    @Test
    fun aCoverDownloadedFromTheOtherImageHostIsNotDownloadedAgain() = runBlocking {
        val chain = chain(official)
        interceptor("bgmimg.anibt.net", cache = cacheWith(official)).intercept(chain)
        assertEquals(listOf(proxy), chain.tried)
        assertEquals(listOf(official), chain.keys)
    }

    @Test
    fun coversCachedUnderTheirOldAddressesAreStillUsed() = runBlocking {
        val original = chain(official)
        interceptor("bgmimg.anibt.net", cache = cacheWith(proxy)).intercept(original)
        assertEquals(listOf(proxy), original.tried)
        assertEquals(listOf(proxy), original.keys)

        val resized = chain(official)
        interceptor("bgmimg.anibt.net", cache = cacheWith(proxyResized)).intercept(resized)
        assertEquals(listOf(proxyResized), resized.tried)
        assertEquals(listOf(proxyResized), resized.keys)

        // 升级前在社区图床下载的缩小版，换成官方 API 以后也不重新下载。
        val switched = chain(proxy)
        interceptor("lain.bgm.tv", cache = cacheWith(proxyResized)).intercept(switched)
        assertEquals(listOf(proxyResized), switched.tried)
        assertEquals(listOf(proxyResized), switched.keys)
    }

    @Test
    fun withoutTheCurrentAddressTheOtherImageHostIsStillTried() = runBlocking {
        val failed = mutableListOf<String>()
        val chain = chain(official, succeed = setOf(proxy))
        val result = interceptor(host = null, failed).intercept(chain)
        assertTrue(result is SuccessResult)
        assertEquals(
            listOf("https://lain.bgm.tv/r/400/pic/cover/l/c4/ca/1_d2tF2.jpg", official, proxy),
            chain.tried,
        )
        assertTrue(failed.isEmpty())
    }

    @Test
    fun anAddressThatNeverAnswersIsSkippedAfterItsTimeLimit() = runBlocking {
        val resized = "https://bgmimg.anibt.net/r/400/pic/cover/l/c4/ca/1_d2tF2.jpg"
        val chain = chain(official, succeed = setOf(proxy), hang = setOf(resized))
        val result = interceptor("bgmimg.anibt.net").intercept(chain)
        assertTrue(result is SuccessResult)
        assertEquals(listOf(resized, proxy), chain.tried)
    }

    @Test
    fun onlyWhenEveryAddressFailsIsTheWorkSentForRefresh() = runBlocking {
        val failed = mutableListOf<String>()
        val chain = chain(official, hang = setOf(official))
        val result = interceptor("bgmimg.anibt.net", failed).intercept(chain)
        assertTrue(result is ErrorResult)
        assertEquals(
            listOf("https://bgmimg.anibt.net/r/400/pic/cover/l/c4/ca/1_d2tF2.jpg", proxy, official),
            chain.tried,
        )
        assertEquals(listOf(official), failed)
    }

    @Test
    fun otherPlatformsImagesPassThroughUntouched() = runBlocking {
        val failed = mutableListOf<String>()
        val anilist = "https://s4.anilist.co/file/anilistcdn/media/anime/cover/large/bx1.jpg"
        val chain = chain(anilist)
        val result = interceptor("bgmimg.anibt.net", failed).intercept(chain)
        assertTrue(result is ErrorResult)
        assertEquals(listOf(anilist), chain.tried)
        assertTrue(failed.isEmpty())
    }

    private companion object {
        const val CACHE_BYTES = 1L shl 20
    }
}
