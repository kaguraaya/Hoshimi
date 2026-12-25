package com.acgcompass.data.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 一个可以安装的新版本：已经过来源、命名、大小和哈希格式的检查，只差下载后核对文件本身。 */
data class UpdateCandidate(
    val version: AppVersion,
    val tag: String,
    val notes: String,
    val pageUrl: String,
    val apkUrl: String,
    val apkName: String,
    val sizeBytes: Long,
    /** 小写十六进制的 SHA-256。 */
    val sha256: String,
)

/** 检查结果。 */
sealed interface ReleaseCheck {
    /** 最新发布不比当前新。 */
    data class UpToDate(val latest: AppVersion) : ReleaseCheck

    data class Available(val candidate: UpdateCandidate) : ReleaseCheck

    /** 最新发布不符合要求（缺安装包、没有哈希、地址不对……），不提供更新。 */
    data class Rejected(val reason: String) : ReleaseCheck
}

/**
 * 读 GitHub「最新发布」接口的回答，决定有没有可装的新版本。所有判断都在这里，不碰网络和 Android，
 * 方便单元测试。
 */
object ReleaseParser {

    /** 安装包大小上限；现在的安装包不到 4 MB，留足余量。 */
    const val MAX_APK_BYTES: Long = 64L * 1024 * 1024

    /** 更新说明最多显示这么多字。 */
    private const val MAX_NOTES_CHARS = 2_000

    private val json = Json { ignoreUnknownKeys = true }
    private val SHA256 = Regex("""^sha256:([0-9a-fA-F]{64})$""")
    private const val MAX_TAG_CHARS_SHOWN = 40
    private const val NO_DIGEST = "发布没有给出安装包的 SHA-256，无法核对"

    @Suppress("ReturnCount") // 逐条检查，哪一条不过就直接给出原因，比嵌套判断好读
    fun parse(body: String, current: AppVersion, endpoints: UpdateEndpoints): ReleaseCheck {
        val release = try {
            json.decodeFromString(GitHubRelease.serializer(), body)
        } catch (e: IllegalArgumentException) { // 包括 SerializationException
            return ReleaseCheck.Rejected("发布信息看不懂（${e.javaClass.simpleName}）")
        }
        if (release.draft || release.prerelease) return ReleaseCheck.Rejected("最新发布是草稿或预发布")
        val version = AppVersion.parseTag(release.tagName)
            ?: return ReleaseCheck.Rejected("发布标签 ${release.tagName.take(MAX_TAG_CHARS_SHOWN)} 不是版本号")
        if (version <= current) return ReleaseCheck.UpToDate(version)
        if (!release.htmlUrl.startsWith(endpoints.releasePagePrefix)) {
            return ReleaseCheck.Rejected("发布页地址不是本项目的")
        }
        val expectedName = "Hoshimi-$version.apk"
        val asset = release.assets.singleOrNull { it.name == expectedName }
            ?: return ReleaseCheck.Rejected("发布里没有 $expectedName")
        val problem = assetProblem(asset, release.tagName, endpoints)
        if (problem != null) return ReleaseCheck.Rejected(problem)
        val sha256 = SHA256.matchEntire(asset.digest.orEmpty())?.groupValues?.get(1)?.lowercase()
            ?: return ReleaseCheck.Rejected(NO_DIGEST)
        return ReleaseCheck.Available(
            UpdateCandidate(
                version = version,
                tag = release.tagName,
                notes = release.body.orEmpty().trim().take(MAX_NOTES_CHARS),
                pageUrl = release.htmlUrl,
                apkUrl = asset.downloadUrl,
                apkName = asset.name,
                sizeBytes = asset.size,
                sha256 = sha256,
            ),
        )
    }

    private fun assetProblem(asset: GitHubAsset, tag: String, endpoints: UpdateEndpoints): String? = when {
        asset.state != "uploaded" -> "安装包还没上传完"
        asset.size <= 0 || asset.size > MAX_APK_BYTES -> "安装包大小不对（${asset.size} 字节）"
        asset.downloadUrl != "${endpoints.downloadPrefix}$tag/${asset.name}" -> "安装包下载地址不是本项目的"
        else -> null
    }
}

@Serializable
internal data class GitHubRelease(
    @SerialName("tag_name") val tagName: String,
    @SerialName("html_url") val htmlUrl: String,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val body: String? = null,
    val assets: List<GitHubAsset> = emptyList(),
)

@Serializable
internal data class GitHubAsset(
    val name: String,
    val size: Long,
    val state: String = "",
    val digest: String? = null,
    @SerialName("browser_download_url") val downloadUrl: String,
)
