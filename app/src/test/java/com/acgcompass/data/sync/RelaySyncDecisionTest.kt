package com.acgcompass.data.sync

import com.acgcompass.core.common.AppError
import com.acgcompass.core.network.interceptor.TOKEN_NOT_FORWARDED_CAUSE
import com.acgcompass.core.network.interceptor.TOKEN_WITHHELD_CAUSE
import com.acgcompass.data.connectivity.syncRelayResult
import com.acgcompass.data.datastore.BangumiTokenRoute
import com.acgcompass.data.datastore.SettingsState
import com.acgcompass.data.datastore.bangumiApiTokenRoute
import com.acgcompass.data.datastore.bangumiTokenRoute
import com.acgcompass.data.datastore.canSendBangumiToken
import com.acgcompass.data.datastore.personalSyncBlocker
import com.acgcompass.domain.connectivity.NetworkCheckState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 经登录中转同步：凭据路线、什么时候问用户要不要开、推送什么时候停、网络状况页怎么说。 */
class RelaySyncDecisionTest {
    private val official = SettingsState()
    private val proxy = SettingsState(bangumiApiBaseUrl = "https://proxy.example/")
    private val notForwardingProxy = SettingsState(bangumiApiBaseUrl = "https://bgmapi.anibt.net/")

    @Test
    fun relaySwitchOverridesTheApiAddressForPersonalRequests() {
        val relayed = notForwardingProxy.copy(bangumiSyncViaRelay = true)

        assertEquals(BangumiTokenRoute.NOT_FORWARDED, notForwardingProxy.bangumiTokenRoute())
        assertEquals(BangumiTokenRoute.RELAY, relayed.bangumiTokenRoute())
        assertTrue(relayed.canSendBangumiToken)
        assertNull(relayed.personalSyncBlocker())
        // 公共请求仍发往这个反代：它不转发凭据这件事不受开关影响。
        assertEquals(BangumiTokenRoute.NOT_FORWARDED, relayed.bangumiApiTokenRoute())
        assertEquals(BangumiTokenRoute.NOT_CONSENTED, proxy.copy(bangumiSyncViaRelay = true).bangumiApiTokenRoute())
    }

    @Test
    fun relayIsOffByDefault() {
        assertFalse(SettingsState().bangumiSyncViaRelay)
    }

    @Test
    fun offerWhenTheProxyBlocksPersonalSync() {
        assertEquals(
            BangumiRelayOffers.PROXY_WITHHELD_REASON,
            BangumiRelayOffers.relayFixableReason(AppError.Unauthorized(cause = TOKEN_WITHHELD_CAUSE), proxy),
        )
        assertEquals(
            BangumiRelayOffers.PROXY_NOT_FORWARDED_REASON,
            BangumiRelayOffers.relayFixableReason(
                AppError.Unauthorized(cause = TOKEN_NOT_FORWARDED_CAUSE),
                notForwardingProxy,
            ),
        )
    }

    @Test
    fun offerWhenOfficialApiIsUnreachable() {
        assertEquals(
            BangumiRelayOffers.OFFLINE_OFFICIAL_REASON,
            BangumiRelayOffers.relayFixableReason(AppError.Network(), official),
        )
        // 用反代时的网络错误是反代自己的问题，中转帮不上。
        assertNull(BangumiRelayOffers.relayFixableReason(AppError.Network(), proxy))
    }

    @Test
    fun noOfferForProblemsTheRelayCannotFix() {
        assertNull(BangumiRelayOffers.relayFixableReason(AppError.Unauthorized(), official)) // 真的登录过期
        assertNull(BangumiRelayOffers.relayFixableReason(AppError.RateLimited(), official))
        assertNull(BangumiRelayOffers.relayFixableReason(AppError.Server(), official))
        // 已经开着时不再问。
        assertNull(
            BangumiRelayOffers.relayFixableReason(AppError.Network(), official.copy(bangumiSyncViaRelay = true)),
        )
    }

    @Test
    fun outboxStopsOnTransientAndUnauthorized() {
        assertTrue(AppError.Network().stopsOutbox())
        assertTrue(AppError.Server().stopsOutbox())
        assertTrue(AppError.RateLimited().stopsOutbox())
        assertTrue(AppError.Unauthorized().stopsOutbox())
        // 单条的问题（条目不存在、字段不对）不影响后面的。
        assertFalse(AppError.NotFound().stopsOutbox())
        assertFalse(AppError.FieldMissing().stopsOutbox())
    }

    @Test
    fun outboxWaitsWhileAccountSwitchIsUnresolved() {
        assertTrue(isAccountSwitchPending(promptShown = true, currentUser = "a", lastSyncedUser = "a"))
        // 登录了另一个账号、同步还没来得及发现：本地修改属于旧账号，先不推。
        assertTrue(isAccountSwitchPending(promptShown = false, currentUser = "b", lastSyncedUser = "a"))
        assertFalse(isAccountSwitchPending(promptShown = false, currentUser = "a", lastSyncedUser = "a"))
        // 第一次登录（没同步过）、或者还不知道当前用户名时不拦。
        assertFalse(isAccountSwitchPending(promptShown = false, currentUser = "a", lastSyncedUser = null))
        assertFalse(isAccountSwitchPending(promptShown = false, currentUser = null, lastSyncedUser = "a"))
    }

    @Test
    fun outboxSummaryExplainsAccountSwitchPause() {
        assertEquals(
            "换了 Bangumi 账号，等处理完旧账号的收藏再推送",
            outboxSummary(canPush = true, pushed = 0, accountSwitchPending = true),
        )
        assertEquals("推送了 2 条", outboxSummary(canPush = true, pushed = 2))
        assertTrue(outboxSummary(canPush = false, pushed = 0, accountSwitchPending = true).startsWith("没登录"))
    }

    @Test
    fun networkStatusItemReflectsServerAndSwitch() {
        assertEquals(NetworkCheckState.OK, syncRelayResult("ok v8 sync=on", enabled = true, elapsed = "80ms").state)
        val onButNotUsed = syncRelayResult("ok v8 sync=on", enabled = false, elapsed = "80ms")
        assertEquals(NetworkCheckState.OK, onButNotUsed.state)
        assertTrue(onButNotUsed.detail.contains("还没打开"))
        assertEquals(
            NetworkCheckState.FAILED,
            syncRelayResult("ok v8 sync=off", enabled = true, elapsed = "80ms").state,
        )
        assertEquals(
            NetworkCheckState.SKIPPED,
            syncRelayResult("ok v8 sync=off", enabled = false, elapsed = "80ms").state,
        )
        assertEquals(NetworkCheckState.FAILED, syncRelayResult("ok v7", enabled = true, elapsed = "80ms").state)
        assertEquals(NetworkCheckState.SKIPPED, syncRelayResult("ok v7", enabled = false, elapsed = "80ms").state)
    }
}
