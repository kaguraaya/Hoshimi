package com.acgcompass.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 列表小封面取图床缩小版：取不小于显示宽度的最小一档，比 800 宽或不是 Bangumi 封面原图时不改。 */
class BangumiCoverSizeTest {
    private val official = "https://lain.bgm.tv/pic/cover/l/c9/f0/8_wK0z3.jpg"
    private val proxy = "https://bgmimg.anibt.net/pic/cover/l/c9/f0/8_wK0z3.jpg"

    @Test
    fun picksSmallestWidthThatIsNotBlurry() {
        assertEquals("https://lain.bgm.tv/r/200/pic/cover/l/c9/f0/8_wK0z3.jpg", bangumiCoverForWidth(official, 198))
        assertEquals("https://lain.bgm.tv/r/400/pic/cover/l/c9/f0/8_wK0z3.jpg", bangumiCoverForWidth(official, 201))
        assertEquals("https://bgmimg.anibt.net/r/800/pic/cover/l/c9/f0/8_wK0z3.jpg", bangumiCoverForWidth(proxy, 640))
    }

    @Test
    fun wideTargetsKeepTheOriginal() {
        assertNull(bangumiCoverForWidth(official, 1080))
    }

    @Test
    fun onlyBangumiCoverOriginalsAreRewritten() {
        assertNull(bangumiCoverForWidth("https://lain.bgm.tv/r/400/pic/cover/l/c9/f0/8_wK0z3.jpg", 200))
        assertNull(bangumiCoverForWidth("https://lain.bgm.tv/pic/crt/l/00/01/1.jpg", 200))
        assertNull(bangumiCoverForWidth("https://s4.anilist.co/file/cover.jpg", 200))
        assertNull(bangumiCoverForWidth("https://example.com/pic/cover/l/c9/f0/8_wK0z3.jpg", 200))
    }

    @Test
    fun landscapeTargetsAreComparedByHeightToo() {
        assertEquals(198, requiredCoverWidth(198, 264))
        assertEquals(300, requiredCoverWidth(120, 400))
        assertEquals(500, requiredCoverWidth(500, null))
    }

    @Test
    fun imagesFollowTheCurrentApiAddress() {
        assertEquals("bgmimg.anibt.net", bangumiImageHostFor("bgmapi.anibt.net"))
        assertEquals("lain.bgm.tv", bangumiImageHostFor("api.bgm.tv"))
        assertNull(bangumiImageHostFor("my-proxy.example"))
        assertEquals(proxy, bangumiImageOnHost(official, "bgmimg.anibt.net"))
        assertEquals(official, bangumiImageOnHost(proxy, "lain.bgm.tv"))
        assertEquals(
            "https://bgmimg.anibt.net/pic/crt/g/7b/3a/1_crt_FEkJM.jpg",
            bangumiImageOnHost("https://lain.bgm.tv/pic/crt/g/7b/3a/1_crt_FEkJM.jpg", "bgmimg.anibt.net"),
        )
    }

    @Test
    fun imagesStayWhenThereIsNothingToMove() {
        assertNull(bangumiImageOnHost(proxy, "bgmimg.anibt.net"))
        assertNull(bangumiImageOnHost(official, null))
        assertNull(bangumiImageOnHost("https://s4.anilist.co/file/cover.jpg", "bgmimg.anibt.net"))
    }

    @Test
    fun movedImagesAlwaysUseHttps() {
        assertEquals(proxy, bangumiImageOnHost("http://lain.bgm.tv/pic/cover/l/c9/f0/8_wK0z3.jpg", "bgmimg.anibt.net"))
        assertEquals(
            proxy,
            bangumiImageOnHost("http://bgmimg.anibt.net/pic/cover/l/c9/f0/8_wK0z3.jpg", "bgmimg.anibt.net"),
        )
    }

    @Test
    fun eachBangumiImageHostHasTheOtherAsBackup() {
        assertTrue(isBangumiImage(official))
        assertTrue(isBangumiImage(proxy))
        assertFalse(isBangumiImage("https://s4.anilist.co/file/cover.jpg"))
        assertEquals("bgmimg.anibt.net", otherBangumiImageHost(official))
        assertEquals("lain.bgm.tv", otherBangumiImageHost(proxy))
        assertNull(otherBangumiImageHost("https://t.vndb.org/cv/1.jpg"))
    }

    @Test
    fun bothImageHostsShareOneCacheKey() {
        assertEquals(official, bangumiImageCacheKey(official))
        assertEquals(official, bangumiImageCacheKey(proxy))
        assertEquals(official, bangumiImageCacheKey("http://bgmimg.anibt.net/pic/cover/l/c9/f0/8_wK0z3.jpg"))
        assertEquals(
            "https://lain.bgm.tv/r/200/pic/cover/l/c9/f0/8_wK0z3.jpg",
            bangumiImageCacheKey("https://bgmimg.anibt.net/r/200/pic/cover/l/c9/f0/8_wK0z3.jpg"),
        )
        assertNull(bangumiImageCacheKey("https://s4.anilist.co/file/cover.jpg"))
    }
}
