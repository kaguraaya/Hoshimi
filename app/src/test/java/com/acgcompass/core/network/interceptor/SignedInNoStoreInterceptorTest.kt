package com.acgcompass.core.network.interceptor

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.nio.file.Files
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

/** 带登录凭据的个人请求不进 HTTP 缓存；公共条目照常缓存。 */
class SignedInNoStoreInterceptorTest : StringSpec({

    fun countNetworkCalls(path: String, token: String?): Int {
        val server = MockWebServer()
        repeat(2) {
            server.enqueue(MockResponse().setBody("{}").setHeader("Cache-Control", "public, max-age=3600"))
        }
        server.start()
        val client = OkHttpClient.Builder()
            .addInterceptor(SignedInNoStoreInterceptor())
            .cache(Cache(Files.createTempDirectory("http-cache").toFile(), 1L * 1024 * 1024))
            .build()
        repeat(2) {
            val builder = Request.Builder().url(server.url(path))
            token?.let { builder.header("Authorization", "Bearer $it") }
            client.newCall(builder.build()).execute().use { it.body?.string() }
        }
        val calls = server.requestCount
        server.shutdown()
        return calls
    }

    "the signed-in account and collections are fetched fresh each time" {
        countNetworkCalls("/v0/me", "token") shouldBe 2
        countNetworkCalls("/v0/users/someone/collections?subject_type=2", "token") shouldBe 2
        countNetworkCalls("/v0/users/-/collections/12", "token") shouldBe 2
    }

    "public subjects keep using the cache, signed in or not" {
        countNetworkCalls("/v0/subjects/12", "token") shouldBe 1
        countNetworkCalls("/v0/subjects/12", null) shouldBe 1
    }

    "other sources are not cached when a credential is attached" {
        countNetworkCalls("/users/@me/animelist", "token") shouldBe 2
    }
})
