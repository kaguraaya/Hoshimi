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

/**
 * 写收藏的请求顺序：确定网页上没有这条时直接新建（一次请求）；拿不准时先修改，404 再新建。
 * 用模拟服务器，不访问 Bangumi。
 */
class BangumiCollectionWriteTest {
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
    fun knownAbsentCreatesDirectly() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(HTTP_ACCEPTED))
        val result = source().updateUserCollection(SUBJECT, type = WISH, remoteAbsent = true)
        assertEquals(AppResult.Success(Unit), result)
        assertEquals(listOf("POST"), methods())
    }

    @Test
    fun unknownTriesUpdateThenCreates() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(HTTP_NOT_FOUND))
        server.enqueue(MockResponse().setResponseCode(HTTP_ACCEPTED))
        val result = source().updateUserCollection(SUBJECT, type = WISH)
        assertEquals(AppResult.Success(Unit), result)
        assertEquals(listOf("PATCH", "POST"), methods())
    }

    @Test
    fun existingIsUpdatedOnce() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(HTTP_NO_CONTENT))
        val result = source().updateUserCollection(SUBJECT, rate = 8)
        assertEquals(AppResult.Success(Unit), result)
        assertEquals(listOf("PATCH"), methods())
    }

    /** 新建必须带状态：没有状态时即使说网页上没有，也照旧先修改。 */
    @Test
    fun knownAbsentWithoutStatusFallsBackToUpdate() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(HTTP_NO_CONTENT))
        source().updateUserCollection(SUBJECT, rate = 8, remoteAbsent = true)
        assertEquals(listOf("PATCH"), methods())
    }

    @Test
    fun createFailureIsReported() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(HTTP_BAD_REQUEST).setBody("""{"title":"Bad Request"}"""))
        val result = source().updateUserCollection(SUBJECT, type = WISH, remoteAbsent = true)
        assertTrue(result is AppResult.Failure)
        assertEquals(listOf("POST"), methods())
    }

    private fun methods(): List<String> = List(server.requestCount) { server.takeRequest().method.orEmpty() }

    private fun source(): BangumiRemoteDataSource {
        val client = OkHttpClient()
        return BangumiRemoteDataSource(
            RetrofitFactory.create(server.url("/").toString(), client).create(BangumiApi::class.java),
            RetrofitFactory.create(server.url("/p1/").toString(), client).create(BangumiNextApi::class.java),
        )
    }

    private companion object {
        const val SUBJECT = 8
        const val WISH = 1
        const val HTTP_ACCEPTED = 202
        const val HTTP_NO_CONTENT = 204
        const val HTTP_BAD_REQUEST = 400
        const val HTTP_NOT_FOUND = 404
    }
}
