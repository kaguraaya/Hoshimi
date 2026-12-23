package com.acgcompass.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BangumiOAuthSecurityTest {
    @Test
    fun `redirect must match scheme host and path exactly`() {
        assertTrue(BangumiOAuthSecurity.isExactRedirect("hoshimi://oauth/bangumi/callback?code=ok&state=s"))
        assertFalse(BangumiOAuthSecurity.isExactRedirect("hoshimi://oauth/bangumi/callback/evil?code=ok"))
        assertFalse(BangumiOAuthSecurity.isExactRedirect("acgcompass://oauth.evil/bangumi/callback?code=ok"))
        assertFalse(BangumiOAuthSecurity.isExactRedirect("hoshimi://oauth/bangumi/callback#code=ok"))
    }

    @Test
    fun `authorization navigation only allows official https hosts`() {
        assertTrue(BangumiOAuthSecurity.isAllowedAuthorizationNavigation("https://bangumi.tv/oauth/authorize"))
        assertTrue(BangumiOAuthSecurity.isAllowedAuthorizationNavigation("https://bgm.tv/login"))
        assertFalse(BangumiOAuthSecurity.isAllowedAuthorizationNavigation("http://bgm.tv/login"))
        assertFalse(BangumiOAuthSecurity.isAllowedAuthorizationNavigation("https://bgm.tv.evil.example/login"))
        assertFalse(BangumiOAuthSecurity.isAllowedAuthorizationNavigation("https://user@bgm.tv/login"))
    }

    @Test
    fun `authorization navigation allows only the configured proxy origin`() {
        val authorizationUrl = "https://oauth.example/oauth/authorize?state=s"
        assertTrue(
            BangumiOAuthSecurity.isAllowedAuthorizationNavigation(
                "https://oauth.example/oauth/session",
                authorizationUrl,
            ),
        )
        assertFalse(
            BangumiOAuthSecurity.isAllowedAuthorizationNavigation(
                "https://oauth.example.evil.test/oauth/session",
                authorizationUrl,
            ),
        )
        assertFalse(
            BangumiOAuthSecurity.isAllowedAuthorizationNavigation(
                "http://oauth.example/oauth/session",
                authorizationUrl,
            ),
        )
    }

    @Test
    fun `state is required on both sides`() {
        assertTrue(BangumiOAuthSecurity.stateMatches("expected", "expected"))
        assertFalse(BangumiOAuthSecurity.stateMatches(null, "expected"))
        assertFalse(BangumiOAuthSecurity.stateMatches("expected", null))
        assertFalse(BangumiOAuthSecurity.stateMatches("expected", "different"))
    }

    @Test
    fun `generated state has adequate entropy and url-safe encoding`() {
        val first = BangumiOAuthSecurity.newState()
        val second = BangumiOAuthSecurity.newState()
        assertTrue(first.length >= 43)
        assertTrue(first.matches(Regex("[A-Za-z0-9_-]+")))
        assertFalse(first == second)
    }

    @Test
    fun `S256 challenge matches the RFC 7636 example`() {
        // RFC 7636 附录 B 的示例值。
        assertEquals(
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            BangumiPkce.codeChallengeS256("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"),
        )
    }

    @Test
    fun `code verifier is 43 url safe characters and fresh every time`() {
        val first = BangumiPkce.newCodeVerifier()
        val second = BangumiPkce.newCodeVerifier()
        assertEquals(43, first.length)
        assertTrue(first.matches(Regex("[A-Za-z0-9_-]{43}")))
        assertFalse(first == second)
        assertEquals(43, BangumiPkce.codeChallengeS256(first).length)
    }

    @Test
    fun `pkce binding accepts only expiry dot signature`() {
        val mac = "A".repeat(43)
        assertEquals("1766480000.$mac", BangumiPkce.bindingOrNull("1766480000.$mac"))
        assertNull(BangumiPkce.bindingOrNull(null))
        assertNull(BangumiPkce.bindingOrNull(""))
        assertNull(BangumiPkce.bindingOrNull("1766480000.${"A".repeat(42)}"))
        assertNull(BangumiPkce.bindingOrNull("176648000.$mac"))
        assertNull(BangumiPkce.bindingOrNull("1766480000.$mac&x=1"))
        assertNull(BangumiPkce.bindingOrNull("1766480000.${"A".repeat(42)}="))
    }
}
