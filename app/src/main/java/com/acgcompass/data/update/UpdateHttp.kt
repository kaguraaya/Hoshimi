package com.acgcompass.data.update

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * 检查和下载更新时允许访问的地址。正式值见 [GITHUB]；单元测试换成本机的模拟服务器。
 *
 * @property latestReleaseUrl 「最新发布」接口。
 * @property releasePagePrefix 发布页地址必须以它开头。
 * @property downloadPrefix 安装包下载地址必须以它开头（后面接 `标签/文件名`）。
 * @property allowedHosts 下载时 GitHub 会跳转到存放文件的域名；每一跳都必须在这个名单里。
 * @property requireHttps 每一跳都必须是 HTTPS（测试用的本机服务器关掉）。
 */
data class UpdateEndpoints(
    val latestReleaseUrl: String,
    val releasePagePrefix: String,
    val downloadPrefix: String,
    val allowedHosts: Set<String>,
    val requireHttps: Boolean = true,
) {
    companion object {
        private const val REPO = "kaguraaya/Hoshimi"

        val GITHUB = UpdateEndpoints(
            latestReleaseUrl = "https://api.github.com/repos/$REPO/releases/latest",
            releasePagePrefix = "https://github.com/$REPO/releases/",
            downloadPrefix = "https://github.com/$REPO/releases/download/",
            allowedHosts = setOf(
                "api.github.com",
                "github.com",
                "objects.githubusercontent.com",
                "release-assets.githubusercontent.com",
            ),
        )
    }
}

/** 检查或下载没成功；[message] 直接给用户看。 */
class UpdateException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * 访问 GitHub 的那一段：查最新发布、下载安装包。
 *
 * [client] 必须关掉自动跳转（见 [UpdateModule]），跳转由这里逐跳检查后再跟；它不带任何登录凭据、Cookie 或
 * 应用里别的请求头，GitHub 只能看到 IP 和 [userAgent]。
 */
class UpdateHttp(
    private val client: OkHttpClient,
    private val endpoints: UpdateEndpoints,
    private val userAgent: String,
) {

    /** 「最新发布」接口的原始回答。 */
    suspend fun fetchLatestRelease(): String = withContext(Dispatchers.IO) {
        val request = baseRequest(endpoints.latestReleaseUrl)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .build()
        execute(request).use { response ->
            when (response.code) {
                HTTP_OK -> readSmallBody(response)
                HTTP_NOT_FOUND -> throw UpdateException("还没有发布过版本")
                HTTP_FORBIDDEN, HTTP_TOO_MANY -> throw UpdateException("GitHub 暂时限制了访问，稍后再试")
                else -> throw UpdateException("GitHub 返回 ${response.code}")
            }
        }
    }

    /**
     * 下载安装包到 [dest]，边下边算 SHA-256；大小或哈希和发布里写的不一致就删掉文件并报错。
     * [onProgress] 参数是已下载字节数和总字节数。
     */
    suspend fun download(candidate: UpdateCandidate, dest: File, onProgress: (Long, Long) -> Unit) =
        withContext(Dispatchers.IO) {
            val expected = "${endpoints.downloadPrefix}${candidate.tag}/${candidate.apkName}"
            if (candidate.apkUrl != expected) throw UpdateException("安装包下载地址不是本项目的")
            val partial = File(dest.parentFile, dest.name + ".part")
            partial.delete()
            try {
                execute(baseRequest(candidate.apkUrl).build()).use { response ->
                    val sha256 = writeChecked(response, candidate, partial, onProgress)
                        ?: throw UpdateException("下载不完整，请重试")
                    if (sha256 != candidate.sha256) throw UpdateException("安装包的 SHA-256 和发布里写的不一致，已删除")
                }
                dest.delete()
                if (!partial.renameTo(dest)) throw UpdateException("保存安装包失败")
            } finally {
                partial.delete()
            }
        }

    /** 把回应写进 [target]，大小必须和发布里写的一致；返回文件的 SHA-256（小写十六进制），没下完返回 null。 */
    private suspend fun writeChecked(
        response: Response,
        candidate: UpdateCandidate,
        target: File,
        onProgress: (Long, Long) -> Unit,
    ): String? {
        val body = response.body?.takeIf { response.code == HTTP_OK }
            ?: throw UpdateException("下载失败：服务器返回 ${response.code}")
        val declared = body.contentLength()
        if (declared >= 0 && declared != candidate.sizeBytes) throw UpdateException("下载的文件大小和发布里写的不一致")
        val digest = MessageDigest.getInstance("SHA-256")
        val total = body.byteStream().use { input ->
            target.outputStream().use { output -> copyCounted(input, output, digest, candidate.sizeBytes, onProgress) }
        }
        // 不完整时返回 null，由调用方报错。
        return digest.digest().joinToString("") { "%02x".format(it) }.takeIf { total == candidate.sizeBytes }
    }

    /** 边拷边算哈希；超过 [limit] 字节就停（抛 [UpdateException]）。返回拷了多少字节。 */
    private suspend fun copyCounted(
        input: InputStream,
        output: OutputStream,
        digest: MessageDigest,
        limit: Long,
        onProgress: (Long, Long) -> Unit,
    ): Long {
        val buffer = ByteArray(BUFFER_BYTES)
        var total = 0L
        var n = input.read(buffer)
        while (n >= 0) {
            coroutineContext.ensureActive()
            total += n
            if (total > limit) throw UpdateException("下载的文件比发布里写的大，已停止")
            digest.update(buffer, 0, n)
            output.write(buffer, 0, n)
            onProgress(total, limit)
            n = input.read(buffer)
        }
        return total
    }

    private fun baseRequest(url: String): Request.Builder =
        Request.Builder().url(checkedUrl(url)).header("User-Agent", userAgent)

    /** 发请求并逐跳跟随跳转：每一跳都要求在允许的域名里（且是 HTTPS），最多跳 [MAX_REDIRECTS] 次。 */
    private fun execute(first: Request): Response {
        var request = first
        repeat(MAX_REDIRECTS + 1) {
            val response = call(request)
            if (!response.isRedirect) return response
            val location = response.header("Location")
            response.close()
            val next = location?.let { request.url.resolve(it)?.toString() }
            request = request.newBuilder().url(checkedUrl(next)).build()
        }
        throw UpdateException("跳转次数太多")
    }

    private fun call(request: Request): Response = try {
        client.newCall(request).execute()
    } catch (e: IOException) {
        throw UpdateException("连不上 GitHub（${e.javaClass.simpleName}）", e)
    }

    /** 检查地址：能解析、（要求时）是 HTTPS、域名在允许的名单里。 */
    private fun checkedUrl(raw: String?): HttpUrl {
        val url = raw?.toHttpUrlOrNull()
        val problem = when {
            url == null -> "地址不对"
            endpoints.requireHttps && !url.isHttps -> "拒绝访问非 HTTPS 地址"
            url.host !in endpoints.allowedHosts -> "拒绝访问 ${url.host}"
            else -> null
        }
        if (problem != null || url == null) throw UpdateException(problem ?: "地址不对")
        return url
    }

    private fun readSmallBody(response: Response): String {
        val body = response.body ?: throw UpdateException("GitHub 没有返回内容")
        val bytes = body.byteStream().use { it.readNBytesCompat(MAX_JSON_BYTES + 1) }
        if (bytes.size > MAX_JSON_BYTES) throw UpdateException("发布信息太大")
        return bytes.toString(Charsets.UTF_8)
    }

    private companion object {
        const val HTTP_OK = 200
        const val HTTP_FORBIDDEN = 403
        const val HTTP_NOT_FOUND = 404
        const val HTTP_TOO_MANY = 429
        const val MAX_REDIRECTS = 5
        const val MAX_JSON_BYTES = 1024 * 1024
        const val BUFFER_BYTES = 64 * 1024
    }
}

private const val READ_CHUNK_BYTES = 8 * 1024

/** 最多读 [limit] 个字节（`InputStream.readNBytes` 要 API 33）。 */
private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(READ_CHUNK_BYTES)
    while (out.size() < limit) {
        val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
        if (n < 0) break
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}
