package com.acgcompass.data.update

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class UpdateHttpTest {

    private val server = MockWebServer()
    private lateinit var endpoints: UpdateEndpoints
    private lateinit var http: UpdateHttp
    private val dir: File = Files.createTempDirectory("update-http").toFile()
    private val apkBytes = ByteArray(200_000) { (it % 251).toByte() }
    private val apkSha = MessageDigest.getInstance("SHA-256").digest(apkBytes).joinToString("") { "%02x".format(it) }

    @Before
    fun setUp() {
        server.start()
        endpoints = UpdateEndpoints(
            latestReleaseUrl = server.url("/repos/kaguraaya/Hoshimi/releases/latest").toString(),
            releasePagePrefix = server.url("/kaguraaya/Hoshimi/releases/").toString(),
            downloadPrefix = server.url("/kaguraaya/Hoshimi/releases/download/").toString(),
            allowedHosts = setOf(server.hostName),
            requireHttps = false,
        )
        // 和正式构建一样关掉自动跳转，由 UpdateHttp 逐跳检查。
        val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build()
        http = UpdateHttp(client, endpoints, "Hoshimi-Android/test")
    }

    @After
    fun tearDown() {
        server.shutdown()
        dir.deleteRecursively()
    }

    private fun candidate(size: Long = apkBytes.size.toLong(), sha: String = apkSha) =
        UpdateTestData.candidate(endpoints = endpoints, sizeBytes = size, sha256 = sha)

    private fun apkResponse(bytes: ByteArray = apkBytes) = MockResponse().setBody(Buffer().write(bytes))

    private fun assertFailsWith(part: String, block: suspend () -> Unit) {
        try {
            runBlocking { block() }
            fail("应失败：$part")
        } catch (e: UpdateException) {
            assertTrue(e.message, e.message.orEmpty().contains(part))
        }
    }

    @Test
    fun latestReleaseSendsOnlyUserAgentAndGitHubHeaders() = runBlocking {
        server.enqueue(MockResponse().setBody("{\"tag_name\":\"v0.59.0\"}"))
        assertEquals("{\"tag_name\":\"v0.59.0\"}", http.fetchLatestRelease())
        val request = server.takeRequest()
        assertEquals("Hoshimi-Android/test", request.getHeader("User-Agent"))
        assertEquals("application/vnd.github+json", request.getHeader("Accept"))
        assertEquals(null, request.getHeader("Authorization"))
        assertEquals(null, request.getHeader("Cookie"))
    }

    @Test
    fun latestReleaseErrorsAreExplained() {
        server.enqueue(MockResponse().setResponseCode(404))
        assertFailsWith("还没有发布过") { http.fetchLatestRelease() }
        server.enqueue(MockResponse().setResponseCode(403))
        assertFailsWith("限制") { http.fetchLatestRelease() }
        server.enqueue(MockResponse().setResponseCode(500))
        assertFailsWith("500") { http.fetchLatestRelease() }
    }

    @Test
    fun downloadFollowsAllowedRedirectAndChecksHash() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/storage/blob?sig=1"))
        server.enqueue(apkResponse())
        val dest = File(dir, "Hoshimi-0.60.0.apk")
        val progress = mutableListOf<Long>()
        http.download(candidate(), dest) { done, _ -> progress += done }
        assertArrayEquals(apkBytes, dest.readBytes())
        assertEquals(apkBytes.size.toLong(), progress.last())
        assertEquals("/kaguraaya/Hoshimi/releases/download/v0.60.0/Hoshimi-0.60.0.apk", server.takeRequest().path)
        assertEquals("/storage/blob?sig=1", server.takeRequest().path)
    }

    @Test
    fun redirectToAnotherHostIsRefused() {
        // 127.0.0.1 和 localhost 是同一台机器，但不在允许的域名里。
        val other = server.url("/x").newBuilder().host("127.0.0.1").build()
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", other.toString()))
        val dest = File(dir, "a.apk")
        assertFailsWith("拒绝访问 127.0.0.1") { http.download(candidate(), dest) { _, _ -> } }
        assertFalse(dest.exists())
    }

    @Test
    fun tooManyRedirectsStop() {
        repeat(7) { server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/again")) }
        assertFailsWith("跳转次数太多") { http.download(candidate(), File(dir, "b.apk")) { _, _ -> } }
    }

    @Test
    fun hashMismatchDeletesTheFile() {
        server.enqueue(apkResponse())
        val dest = File(dir, "c.apk")
        assertFailsWith("SHA-256") { http.download(candidate(sha = "0".repeat(64)), dest) { _, _ -> } }
        assertFalse(dest.exists())
        assertFalse(File(dir, "c.apk.part").exists())
    }

    @Test
    fun sizeMismatchIsRefused() {
        server.enqueue(apkResponse())
        assertFailsWith("大小") { http.download(candidate(size = 1_000), File(dir, "d.apk")) { _, _ -> } }
        // 没有声明长度（分块传输）时，边下边数，超过就停。
        server.enqueue(MockResponse().setChunkedBody(Buffer().write(apkBytes), 4096))
        assertFailsWith("比发布里写的大") { http.download(candidate(size = 1_000), File(dir, "e.apk")) { _, _ -> } }
        server.enqueue(MockResponse().setChunkedBody(Buffer().write(apkBytes), 4096))
        assertFailsWith("不完整") {
            http.download(candidate(size = apkBytes.size + 10L), File(dir, "f.apk")) { _, _ -> }
        }
    }

    @Test
    fun downloadUrlOutsideTheProjectIsNotRequested() {
        val bad = candidate().copy(apkUrl = server.url("/someone/else.apk").toString())
        assertFailsWith("不是本项目的") { http.download(bad, File(dir, "g.apk")) { _, _ -> } }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun plainHttpIsRefusedWhenHttpsIsRequired() {
        val strict = UpdateHttp(OkHttpClient(), endpoints.copy(requireHttps = true), "ua")
        assertFailsWith("非 HTTPS") { strict.fetchLatestRelease() }
        assertEquals(0, server.requestCount)
    }
}
