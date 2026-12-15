package com.acgcompass.data.remote.bangumi

import com.acgcompass.core.common.ApplicationScope
import com.acgcompass.data.datastore.SettingsDataStore
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn

/** 用户是否允许一键登录经登录中转服务（登录页、账号密码、验证码和令牌换取都经过它）。 */
interface BangumiOAuthRelaySwitch {
    /** 最近读到的值，给界面判断按钮可不可用。 */
    fun enabled(): Boolean

    /** 发请求前读当前值。 */
    suspend fun current(): Boolean

    companion object {
        /** 测试和没有设置项时用：一直允许。 */
        val ALWAYS_ON: BangumiOAuthRelaySwitch = object : BangumiOAuthRelaySwitch {
            override fun enabled(): Boolean = true
            override suspend fun current(): Boolean = true
        }
    }
}

@Singleton
class BangumiOAuthRelaySwitchImpl @Inject constructor(
    private val settings: SettingsDataStore,
    @ApplicationScope scope: CoroutineScope,
) : BangumiOAuthRelaySwitch {
    private val state = settings.bangumiOAuthViaRelay.stateIn(scope, SharingStarted.Eagerly, true)

    override fun enabled(): Boolean = state.value

    override suspend fun current(): Boolean = settings.bangumiOAuthViaRelay.first()
}
