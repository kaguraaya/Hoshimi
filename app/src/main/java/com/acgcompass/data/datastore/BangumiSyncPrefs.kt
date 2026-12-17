package com.acgcompass.data.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.bangumiSyncDataStore: DataStore<Preferences> by preferencesDataStore(name = "bangumi_sync_state")

/**
 * 增量同步的进度：上次同步看到的最新收藏更新时间（Bangumi 的时间），以及上次完整拉取全部收藏的时间。
 * 只对 [username] 这个账号有效。
 */
data class BangumiSyncMark(val username: String, val highWaterMillis: Long, val lastFullSyncAt: Long)

/**
 * 收藏同步自己的小状态（不是用户设置，不进备份）：增量同步进度，以及「登录后同步不了，可以开启经登录中转同步」的提示。
 */
@Singleton
class BangumiSyncPrefs @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val store: DataStore<Preferences> get() = context.bangumiSyncDataStore

    /** 等着问用户要不要开启经登录中转同步：为什么现在同步不了的一句话；没有时为 null。 */
    val relayOffer: Flow<String?> = store.data.map { it[RELAY_OFFER]?.takeIf(String::isNotBlank) }

    /** 这次登录以来用户已经说过「暂不」：同步失败时不再弹出提示（下次登录重新计算）。 */
    suspend fun relayOfferDeclined(): Boolean = store.data.first()[RELAY_OFFER_DECLINED] == true

    suspend fun offerRelay(reason: String) {
        store.edit { it[RELAY_OFFER] = reason }
    }

    /** 用户回应了提示：[declined] 为 true 表示「暂不」。 */
    suspend fun answerRelayOffer(declined: Boolean) {
        store.edit {
            it.remove(RELAY_OFFER)
            it[RELAY_OFFER_DECLINED] = declined
        }
    }

    /** 重新登录：之前的「暂不」作废，这次登录同步不了时再问一次。 */
    suspend fun resetRelayOffer() {
        store.edit {
            it.remove(RELAY_OFFER)
            it.remove(RELAY_OFFER_DECLINED)
        }
    }

    /** [username] 的增量同步进度；没有或属于别的账号时为 null。 */
    suspend fun syncMark(username: String): BangumiSyncMark? {
        val prefs = store.data.first()
        val highWater = prefs[MARK_HIGH_WATER]?.takeIf { prefs[MARK_USER] == username } ?: return null
        return BangumiSyncMark(
            username = username,
            highWaterMillis = highWater,
            lastFullSyncAt = prefs[MARK_LAST_FULL_AT] ?: 0L,
        )
    }

    suspend fun saveSyncMark(mark: BangumiSyncMark) {
        store.edit {
            it[MARK_USER] = mark.username
            it[MARK_HIGH_WATER] = mark.highWaterMillis
            it[MARK_LAST_FULL_AT] = mark.lastFullSyncAt
        }
    }

    /** 换账号、退出登录后清掉，下一次同步完整拉取。 */
    suspend fun clearSyncMark() {
        store.edit {
            it.remove(MARK_USER)
            it.remove(MARK_HIGH_WATER)
            it.remove(MARK_LAST_FULL_AT)
        }
    }

    private companion object {
        val RELAY_OFFER = stringPreferencesKey("relay_offer")
        val RELAY_OFFER_DECLINED = booleanPreferencesKey("relay_offer_declined")
        val MARK_USER = stringPreferencesKey("mark_user")
        val MARK_HIGH_WATER = longPreferencesKey("mark_high_water")
        val MARK_LAST_FULL_AT = longPreferencesKey("mark_last_full_at")
    }
}
