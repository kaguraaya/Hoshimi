package com.acgcompass.data.remote.bangumi

import com.acgcompass.core.common.AppResult
import com.acgcompass.core.network.RetrofitFactory
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 短评接口：服务器出错要报失败（详情页显示「没连上」），只有 404 才当作没有短评。用模拟服务器，不访问 next.bgm.tv。 */
class BangumiCommentsFailureTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun serverErrorIsFailureNotEmpty() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(HTTP_UNAVAILABLE))
        assertTrue(source().getSubjectComments(8) is AppResult.Failure)
    }

    @Test
    fun notFoundMeansNoComments() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(HTTP_NOT_FOUND))
        assertEquals(AppResult.Success(emptyList<BangumiComment>()), source().getSubjectComments(8))
    }

    @Test
    fun successParsesComments() = runBlocking {
        server.enqueue(
            MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"data":[{"user":{"nickname":"小明"},"rate":8,"comment":"好看"}],"total":1}"""),
        )
        val result = source().getSubjectComments(8) as AppResult.Success
        assertEquals("好看", result.data.single().text)
    }

    private fun source(): BangumiRemoteDataSource {
        val client = OkHttpClient()
        return BangumiRemoteDataSource(
            RetrofitFactory.create(server.url("/").toString(), client).create(BangumiApi::class.java),
            RetrofitFactory.create(server.url("/p1/").toString(), client).create(BangumiNextApi::class.java),
        )
    }

    private companion object {
        const val HTTP_UNAVAILABLE = 503
        const val HTTP_NOT_FOUND = 404
    }
}
