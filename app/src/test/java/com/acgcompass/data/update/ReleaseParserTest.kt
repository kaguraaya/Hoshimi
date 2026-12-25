package com.acgcompass.data.update

import com.acgcompass.data.update.UpdateTestData.SHA
import com.acgcompass.data.update.UpdateTestData.release
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseParserTest {

    private val current = AppVersion(0, 59, 0)
    private val endpoints = UpdateEndpoints.GITHUB

    private fun parse(body: String) = ReleaseParser.parse(body, current, endpoints)

    private fun assertRejected(body: String, reasonPart: String) {
        val result = parse(body)
        assertTrue("应拒绝：$result", result is ReleaseCheck.Rejected)
        assertTrue((result as ReleaseCheck.Rejected).reason, result.reason.contains(reasonPart))
    }

    @Test
    fun newerReleaseWithEverythingInPlaceIsAvailable() {
        val result = parse(release()) as ReleaseCheck.Available
        with(result.candidate) {
            assertEquals(AppVersion(0, 60, 0), version)
            assertEquals("v0.60.0", tag)
            assertEquals("Hoshimi-0.60.0.apk", apkName)
            assertEquals("https://github.com/kaguraaya/Hoshimi/releases/download/v0.60.0/Hoshimi-0.60.0.apk", apkUrl)
            assertEquals(3_683_320L, sizeBytes)
            assertEquals(SHA, sha256)
            assertEquals("- 打开应用时检查新版本", notes)
        }
    }

    @Test
    fun uppercaseDigestIsNormalized() {
        val result = parse(release(digest = "sha256:${SHA.uppercase()}")) as ReleaseCheck.Available
        assertEquals(SHA, result.candidate.sha256)
    }

    @Test
    fun sameOrOlderVersionIsUpToDate() {
        assertEquals(ReleaseCheck.UpToDate(AppVersion(0, 59, 0)), parse(release(tag = "v0.59.0")))
        assertEquals(ReleaseCheck.UpToDate(AppVersion(0, 58, 0)), parse(release(tag = "v0.58.0")))
    }

    @Test
    fun rejectsDraftsPrereleasesAndOddTags() {
        assertRejected(release(draft = true), "草稿")
        assertRejected(release(prerelease = true), "预发布")
        assertRejected(release(tag = "v0.60.0-beta"), "不是版本号")
        assertRejected("{not json", "看不懂")
    }

    @Test
    fun rejectsMissingOrUnverifiableAsset() {
        assertRejected(release(assetName = "Hoshimi-0.60.0-debug.apk"), "没有 Hoshimi-0.60.0.apk")
        assertRejected(release(digest = null), "SHA-256")
        assertRejected(release(digest = "md5:abc"), "SHA-256")
        assertRejected(release(digest = "sha256:1234"), "SHA-256")
        assertRejected(release(state = "open"), "没上传完")
        assertRejected(release(size = 0), "大小")
        assertRejected(release(size = ReleaseParser.MAX_APK_BYTES + 1), "大小")
    }

    @Test
    fun rejectsDownloadsAndPagesOutsideThisProject() {
        assertRejected(
            release(downloadUrl = "https://github.com/someone/Hoshimi/releases/download/v0.60.0/Hoshimi-0.60.0.apk"),
            "下载地址",
        )
        assertRejected(release(downloadUrl = "https://evil.example/Hoshimi-0.60.0.apk"), "下载地址")
        assertRejected(
            release(downloadUrl = "https://github.com/kaguraaya/Hoshimi/releases/download/v0.59.0/Hoshimi-0.60.0.apk"),
            "下载地址",
        )
        assertRejected(release(htmlUrl = "https://github.com/someone/Hoshimi/releases/tag/v0.60.0"), "发布页")
    }

    @Test
    fun longNotesAreCut() {
        val result = parse(release(body = "长".repeat(5_000))) as ReleaseCheck.Available
        assertEquals(2_000, result.candidate.notes.length)
    }
}
