package com.acgcompass.feature.auth

import com.acgcompass.core.network.NetworkOutcome
import org.junit.Assert.assertEquals
import org.junit.Test

/** 登录页打不开时：页面还没显示过、又是连接类失败，自动重试一次；其余直接给说明。 */
class LoginLoadPolicyTest {
    @Test
    fun firstConnectionTimeoutRetriesOnceThenShowsError() {
        val policy = LoginLoadPolicy()

        assertEquals(LoginLoadDecision.RETRY, policy.onFailure(NetworkOutcome.TIMEOUT, contentShown = false))
        assertEquals(LoginLoadDecision.SHOW_ERROR, policy.onFailure(NetworkOutcome.TIMEOUT, contentShown = false))
    }

    @Test
    fun userRetryGivesAnotherAutomaticRetry() {
        val policy = LoginLoadPolicy()
        policy.onFailure(NetworkOutcome.CONNECT_FAILED, contentShown = false)
        policy.onFailure(NetworkOutcome.CONNECT_FAILED, contentShown = false)

        policy.reset()

        assertEquals(LoginLoadDecision.RETRY, policy.onFailure(NetworkOutcome.DNS_FAILED, contentShown = false))
    }

    @Test
    fun serverErrorsAndTlsFailuresAreNotRetried() {
        val policy = LoginLoadPolicy()

        assertEquals(LoginLoadDecision.SHOW_ERROR, policy.onFailure(NetworkOutcome.UNAVAILABLE, contentShown = false))
        assertEquals(LoginLoadDecision.SHOW_ERROR, policy.onFailure(NetworkOutcome.TLS_FAILED, contentShown = false))
    }

    @Test
    fun failuresAfterThePageWasShownAreNotRetried() {
        val policy = LoginLoadPolicy()

        assertEquals(LoginLoadDecision.SHOW_ERROR, policy.onFailure(NetworkOutcome.TIMEOUT, contentShown = true))
    }
}
