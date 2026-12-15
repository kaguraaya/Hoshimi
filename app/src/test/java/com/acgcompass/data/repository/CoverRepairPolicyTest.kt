package com.acgcompass.data.repository

import com.acgcompass.data.local.entity.SourceLinkEntity
import com.acgcompass.domain.model.SourceId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 封面取不到时的后台刷新：同一部有冷却、短时间内有总数上限，只刷有 Bangumi 条目的作品。 */
class CoverRepairPolicyTest {
    private val hour = 60L * 60 * 1_000
    private val minute = 60L * 1_000

    @Test
    fun theSameWorkWaitsTwelveHours() {
        val policy = CoverRepairPolicy()
        assertTrue(policy.admit("8", 0))
        assertFalse(policy.admit("8", 11 * hour))
        assertTrue(policy.admit("8", 12 * hour))
    }

    @Test
    fun atMostTwentyWorksInTenMinutes() {
        val policy = CoverRepairPolicy()
        repeat(20) { assertTrue(policy.admit("w$it", it * 1_000L)) }
        assertFalse(policy.admit("w20", 30_000))
        assertTrue(policy.admit("w21", 10 * minute))
    }

    @Test
    fun onlyWorksWithABangumiSubjectAreRefreshed() {
        assertEquals(8, bangumiSubjectIdFor("8", SourceId.BANGUMI.name, emptyList()))
        assertEquals(
            253,
            bangumiSubjectIdFor("anilist:1", SourceId.ANILIST.name, listOf(link(SourceId.BANGUMI, "253"))),
        )
        assertNull(bangumiSubjectIdFor("anilist:1", SourceId.ANILIST.name, listOf(link(SourceId.TENRAI, "9"))))
        assertNull(bangumiSubjectIdFor("v17", SourceId.VNDB.name, emptyList()))
    }

    private fun link(source: SourceId, item: String) = SourceLinkEntity(
        id = "l-$item",
        workId = "anilist:1",
        sourceId = source.name,
        sourceItemId = item,
        matchConfidence = 1f,
        userOverridden = false,
        linkedAt = 0,
    )
}
