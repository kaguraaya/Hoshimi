package com.acgcompass.data.repository

import org.junit.Assert.assertEquals
import org.junit.Test

/** 一键登录成功后底部那句提示：写出账号名，经登录中转时说明收藏走哪条路。 */
class BangumiLoggedInNoticeTest {
    @Test
    fun relayLoginNamesTheAccountAndTheSyncRoute() {
        assertEquals("已登录 Bangumi（kaguya），收藏会经登录中转同步。", bangumiLoggedInNotice("kaguya", viaRelay = true))
    }

    @Test
    fun directLoginNamesTheAccount() {
        assertEquals("已登录 Bangumi（kaguya）。", bangumiLoggedInNotice("kaguya", viaRelay = false))
    }

    @Test
    fun missingNameStillSaysLoggedIn() {
        assertEquals("已登录 Bangumi。", bangumiLoggedInNotice(null, viaRelay = false))
        assertEquals("已登录 Bangumi，收藏会经登录中转同步。", bangumiLoggedInNotice(" ", viaRelay = true))
    }
}
