package com.acgcompass.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.acgcompass.core.network.RetrofitFactory
import com.acgcompass.data.local.AcgCompassDatabase
import com.acgcompass.data.local.entity.SourceLinkEntity
import com.acgcompass.data.remote.bangumi.BangumiApi
import com.acgcompass.data.remote.bangumi.BangumiNextApi
import com.acgcompass.data.remote.bangumi.BangumiRemoteDataSource
import com.acgcompass.domain.model.SourceId
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 用户手动指定的源链接归属：自动匹配、跨源补齐、读取顺序都不能把它换到别的作品下。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ManualLinkOwnershipTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: AcgCompassDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AcgCompassDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun pinnedLinkWinsOverNewerAutomaticLinkForSameItem() = runBlocking {
        val dao = db.sourceLinkDao()
        dao.upsert(link(id = "A:TENRAI:7", workId = "A", pinned = true, linkedAt = 1L))
        dao.upsert(link(id = "B:TENRAI:7", workId = "B", pinned = false, linkedAt = 2L))

        assertEquals("A", dao.getBySourceItem(SourceId.TENRAI.name, "7")?.workId)
    }

    @Test
    fun workLinksListPinnedFirstThenNewest() = runBlocking {
        val dao = db.sourceLinkDao()
        dao.upsert(link(id = "A:TENRAI:old", workId = "A", itemId = "old", pinned = false, linkedAt = 1L))
        dao.upsert(link(id = "A:TENRAI:new", workId = "A", itemId = "new", pinned = false, linkedAt = 3L))
        dao.upsert(link(id = "A:TENRAI:mine", workId = "A", itemId = "mine", pinned = true, linkedAt = 2L))

        assertEquals(listOf("mine", "new", "old"), dao.getByWork("A").map { it.sourceItemId })
    }

    @Test
    fun crossSourceLinkSkipsItemPinnedToAnotherWork() = runBlocking {
        val dao = db.sourceLinkDao()
        dao.upsert(link(id = "A:TENRAI:7", workId = "A", pinned = true, linkedAt = 1L))

        val linked = writer().persistSourceLink("B", SourceId.TENRAI, "7", confidence = 0.9)

        assertFalse(linked)
        assertTrue(dao.getByWork("B").isEmpty())
        assertEquals("A", dao.getBySourceItem(SourceId.TENRAI.name, "7")?.workId)
    }

    @Test
    fun crossSourceLinkStillWritesUnpinnedItems() = runBlocking {
        val dao = db.sourceLinkDao()
        dao.upsert(link(id = "A:TENRAI:7", workId = "A", pinned = false, linkedAt = 1L))

        assertTrue(writer().persistSourceLink("B", SourceId.TENRAI, "7", confidence = 0.9))
        assertTrue(writer().persistSourceLink("A", SourceId.ANILIST, "9", confidence = 0.9))
        assertEquals(listOf("7"), dao.getByWork("B").map { it.sourceItemId })
    }

    private fun writer(): WorkRowWriter {
        val retrofit = RetrofitFactory.create("http://localhost/", OkHttpClient())
        val bangumi = BangumiRemoteDataSource(
            retrofit.create(BangumiApi::class.java),
            retrofit.create(BangumiNextApi::class.java),
        )
        return WorkRowWriter(
            workDao = db.workDao(),
            cacheDao = db.cacheDao(),
            sourceLinkDao = db.sourceLinkDao(),
            ratingDao = db.ratingDao(),
            workTagWriter = WorkTagWriter(db.tagDao(), db.workDao()),
            workFeatureRepository = WorkFeatureRepositoryImpl(db.workFeatureDao(), bangumi, TestDispatchers()),
        )
    }

    private fun link(id: String, workId: String, pinned: Boolean, linkedAt: Long, itemId: String = "7") =
        SourceLinkEntity(
            id = id,
            workId = workId,
            sourceId = SourceId.TENRAI.name,
            sourceItemId = itemId,
            matchConfidence = 0.5f,
            userOverridden = pinned,
            linkedAt = linkedAt,
        )
}
