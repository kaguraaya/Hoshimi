package com.acgcompass.data.remote.bangumi

import com.acgcompass.core.common.AppError
import com.acgcompass.core.common.AppResult
import com.acgcompass.core.network.BangumiLoginCheck
import com.acgcompass.core.network.LoginPkceResult
import com.acgcompass.core.security.BangumiPkce
import com.acgcompass.domain.auth.BangumiPkceProof
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import okhttp3.Headers.Companion.headersOf
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.Response

private val ON = BangumiOAuthRelaySwitch.ALWAYS_ON

class BangumiOAuthClientTest : StringSpec({
    "missing build credentials disable authorization without a network request" {
        val api = RecordingOAuthApi()
        val client = BangumiOAuthClient(api, defaultClientId = "", defaultClientSecret = "", oauthProxyBaseUrl = "", ON)

        (client.buildAuthorizeUrl("state") is AppResult.Failure) shouldBe true
        (client.exchangeCode("code", "state") is AppResult.Failure) shouldBe true
        api.exchangeCalls shouldBe 0
    }

    "authorization URL uses only the official host exact callback and caller state" {
        val client = BangumiOAuthClient(RecordingOAuthApi(), "client-id", "client-secret", "", ON)
        val request = (client.buildAuthorizeUrl("csrf-state") as AppResult.Success).data
        val url = request.authorizeUrl.toHttpUrl()

        url.host shouldBe com.acgcompass.core.network.NetworkConstants.BANGUMI_OAUTH_BASE_URL.toHttpUrl().host
        url.encodedPath shouldBe "/oauth/authorize"
        url.queryParameter("client_id") shouldBe "client-id"
        url.queryParameter("redirect_uri") shouldBe
            com.acgcompass.core.network.NetworkConstants.BANGUMI_OAUTH_REDIRECT_URI
        url.queryParameter("state") shouldBe "csrf-state"
    }

    "HTTPS proxy changes authorization and token transport endpoints" {
        val client = BangumiOAuthClient(
            RecordingOAuthApi(),
            "client-id",
            "client-secret",
            "https://oauth.example",
            ON,
        )

        client.tokenEndpoint() shouldBe "https://oauth.example/oauth/access_token"
        val authorizeUrl = (client.buildAuthorizeUrl("state") as AppResult.Success).data.authorizeUrl.toHttpUrl()
        authorizeUrl.host shouldBe "oauth.example"
        authorizeUrl.encodedPath shouldBe "/oauth/authorize"
    }

    "proxy configuration enables OAuth without embedding a client secret" {
        val client = BangumiOAuthClient(RecordingOAuthApi(), "client-id", "", "https://oauth.example/oauth/", ON)

        client.isAvailable() shouldBe true
        client.tokenEndpoint() shouldBe "https://oauth.example/oauth/access_token"
    }

    "non HTTPS proxy configuration falls back to the official token endpoint" {
        val client = BangumiOAuthClient(
            RecordingOAuthApi(),
            "client-id",
            "client-secret",
            "http://oauth.example/private/",
            ON,
        )

        client.tokenEndpoint() shouldBe
            com.acgcompass.core.network.NetworkConstants.BANGUMI_OAUTH_BASE_URL
                .toHttpUrl()
                .newBuilder()
                .addPathSegment("access_token")
                .build()
                .toString()
    }

    "turning the relay off disables one-click login when the build has no secret" {
        val off = object : BangumiOAuthRelaySwitch {
            override fun enabled() = false
            override suspend fun current() = false
        }
        val client = BangumiOAuthClient(RecordingOAuthApi(), "client-id", "", "https://oauth.example/oauth/", off)

        client.relayConfigured shouldBe true
        client.isAvailable() shouldBe false
        client.canRefresh() shouldBe false
        (client.buildAuthorizeUrl("state") is AppResult.Failure) shouldBe true
    }

    "relay authorization carries an S256 challenge of the returned verifier" {
        val client = BangumiOAuthClient(RecordingOAuthApi(), "client-id", "", "https://oauth.example", ON)
        val request = (client.buildAuthorizeUrl("state", codeVerifier = VERIFIER) as AppResult.Success).data
        val url = request.authorizeUrl.toHttpUrl()

        request.codeVerifier shouldBe VERIFIER
        url.queryParameter("code_challenge") shouldBe BangumiPkce.codeChallengeS256(VERIFIER)
        url.queryParameter("code_challenge_method") shouldBe "S256"
    }

    "direct authorization to Bangumi carries no PKCE parameters" {
        val client = BangumiOAuthClient(RecordingOAuthApi(), "client-id", "client-secret", "", ON)
        val request = (client.buildAuthorizeUrl("state", codeVerifier = VERIFIER) as AppResult.Success).data
        val url = request.authorizeUrl.toHttpUrl()

        request.codeVerifier shouldBe null
        url.queryParameter("code_challenge") shouldBe null
        url.queryParameter("code_challenge_method") shouldBe null
    }

    "relay token exchange sends the verifier and binding and records the relay result" {
        val api = RecordingOAuthApi(exchangeHeaders = headersOf("x-hoshimi-pkce", "verified"))
        val check = BangumiLoginCheck()
        val client = BangumiOAuthClient(api, "client-id", "", "https://oauth.example", ON, check)

        (client.exchangeCode("code", "state", BangumiPkceProof(VERIFIER, BINDING)) is AppResult.Success) shouldBe true
        api.lastVerifier shouldBe VERIFIER
        api.lastBinding shouldBe BINDING
        check.last shouldBe LoginPkceResult.VERIFIED
    }

    "an old relay that reports nothing is recorded as not reported" {
        val check = BangumiLoginCheck()
        val client = BangumiOAuthClient(RecordingOAuthApi(), "client-id", "", "https://oauth.example", ON, check)

        client.exchangeCode("code", "state")
        check.last shouldBe LoginPkceResult.NOT_REPORTED
    }

    "direct token exchange never sends PKCE fields" {
        val api = RecordingOAuthApi()
        val check = BangumiLoginCheck()
        val client = BangumiOAuthClient(api, "client-id", "client-secret", "", ON, check)

        client.exchangeCode("code", "state", BangumiPkceProof(VERIFIER, BINDING))
        api.lastVerifier shouldBe null
        api.lastBinding shouldBe null
        check.last shouldBe LoginPkceResult.DIRECT
    }

    "refresh rejected by Bangumi with invalid_grant counts as invalid credentials" {
        val api = RecordingOAuthApi(refreshError = 400 to """{"error":"invalid_grant","error_description":"x"}""")
        val client = BangumiOAuthClient(api, "client-id", "", "https://oauth.example", ON)

        val result = client.refreshToken("refresh")
        result.shouldBeInstanceOf<AppResult.Failure>()
        result.error.shouldBeInstanceOf<AppError.Unauthorized>()
    }

    "a relay parameter error on refresh stays a retryable failure" {
        val api = RecordingOAuthApi(refreshError = 400 to """{"error":"invalid_refresh_token_request"}""")
        val client = BangumiOAuthClient(api, "client-id", "", "https://oauth.example", ON)

        val result = client.refreshToken("refresh")
        result.shouldBeInstanceOf<AppResult.Failure>()
        (result.error is AppError.Unauthorized) shouldBe false
    }

    "a non JSON 400 on refresh stays a retryable failure" {
        val api = RecordingOAuthApi(refreshError = 400 to "<html>bad</html>")
        val client = BangumiOAuthClient(api, "client-id", "", "https://oauth.example", ON)

        val result = client.refreshToken("refresh")
        result.shouldBeInstanceOf<AppResult.Failure>()
        (result.error is AppError.Unauthorized) shouldBe false
    }
})

private const val VERIFIER = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
private const val BINDING = "1766480000.AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"

private class RecordingOAuthApi(
    private val exchangeHeaders: okhttp3.Headers = headersOf(),
    private val refreshError: Pair<Int, String>? = null,
) : BangumiOAuthApi {
    var exchangeCalls: Int = 0
    var lastVerifier: String? = null
    var lastBinding: String? = null

    override suspend fun exchangeCode(
        endpoint: String,
        clientId: String,
        clientSecret: String?,
        code: String,
        redirectUri: String,
        state: String,
        grantType: String,
        codeVerifier: String?,
        pkceBinding: String?,
    ): Response<BangumiTokenResponseDto> {
        exchangeCalls++
        lastVerifier = codeVerifier
        lastBinding = pkceBinding
        return Response.success(BangumiTokenResponseDto(accessToken = "token"), exchangeHeaders)
    }

    override suspend fun refreshToken(
        endpoint: String,
        clientId: String,
        clientSecret: String?,
        refreshToken: String,
        redirectUri: String,
        grantType: String,
    ): Response<BangumiTokenResponseDto> = refreshError?.let { (code, body) ->
        Response.error(code, body.toResponseBody("application/json".toMediaType()))
    } ?: Response.success(BangumiTokenResponseDto(accessToken = "token"))
}
