package com.acgcompass.app

import android.app.Application
import android.graphics.drawable.ColorDrawable
import androidx.test.core.app.ApplicationProvider
import coil.annotation.ExperimentalCoilApi
import coil.decode.DataSource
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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 封面地址的尝试顺序、等太久换下一个、全部没取到才交给后台刷新。 */
@OptIn(ExperimentalCoilApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BangumiCoverSizeInterceptorTest {
    private val official = "https://lain.bgm.tv/pic/cover/l/c4/ca/1_d2tF2.jpg"
    private val proxy = "https://bgmimg.anibt.net/pic/cover/l/c4/ca/1_d2tF2.jpg"

    /** 按地址决定结果：在 [succeed] 里的成功，在 [hang] 里的一直不返回，其余失败。 */
    private class FakeChain(
        override val request: ImageRequest,
        private val succeed: Set<String> = emptySet(),
        private val hang: Set<String> = emptySet(),
    ) : Interceptor.Chain {
        val tried = mutableListOf<String>()
        override val size: Size = Size(330, 495)
        override fun withSize(size: Size): Interceptor.Chain = this
        override fun withRequest(request: ImageRequest): Interceptor.Chain = this
        override suspend fun proceed(request: ImageRequest): ImageResult {
            val url = request.data.toString()
            tried += url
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

    private fun interceptor(host: String?, failed: MutableList<String> = mutableListOf()) = BangumiCoverSizeInterceptor(
        diskCache = { null },
        imageHost = { host },
        onAllFailed = { failed += it },
        attemptTimeoutMillis = { _, _ -> 200L },
    )

    @Test
    fun oldOfficialAddressesAreFetchedFromTheCurrentImageHost() = runBlocking {
        val chain = chain(official, succeed = setOf("https://bgmimg.anibt.net/r/400/pic/cover/l/c4/ca/1_d2tF2.jpg"))
        val result = interceptor("bgmimg.anibt.net").intercept(chain)
        assertTrue(result is SuccessResult)
        assertEquals(listOf("https://bgmimg.anibt.net/r/400/pic/cover/l/c4/ca/1_d2tF2.jpg"), chain.tried)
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
}
