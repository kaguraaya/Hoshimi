package com.acgcompass.core.network.di

import com.acgcompass.BuildConfig
import com.acgcompass.core.network.BangumiNetworkConfigProvider
import com.acgcompass.core.network.NetworkCredentialProvider
import com.acgcompass.core.network.interceptor.AuthInterceptor
import com.acgcompass.core.network.interceptor.BangumiBaseUrlInterceptor
import com.acgcompass.core.network.interceptor.RateLimitInterceptor
import com.acgcompass.core.network.interceptor.RateLimiterRegistry
import com.acgcompass.core.network.interceptor.TimeoutInterceptor
import com.acgcompass.core.network.interceptor.UserAgentInterceptor
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * 拦截器链 Hilt 模块。
 *
 * 以单例提供拦截器与每源限流注册表，由 [NetworkModule] 安装到 REST / AI 的 [okhttp3.OkHttpClient]
 * （REST：应用层 `UserAgent → Auth → BangumiBaseUrl → Timeout → 网络活动记录`，限流装在网络层）：
 * - [UserAgentInterceptor]：注入 `Hoshimi/{versionName} (+项目主页)` 合规 UA。
 * - [AuthInterceptor]：按请求标注的源从 [NetworkCredentialProvider] 注入鉴权，无凭据透传。
 * - [BangumiBaseUrlInterceptor]：按设置把 Bangumi 请求改写到官方 / 社区反代 / 自定义地址，非官方且未同意时去掉 Token。
 * - [RateLimitInterceptor]：每源独立限流，接近预算上限时主动错峰；装在网络层，命中 HTTP 缓存的响应不占额度。
 * - [TimeoutInterceptor]：强化 10s 超时。
 *
 * 不在此处硬编码任何 key/token；版本号取自 [BuildConfig.VERSION_NAME]。
 */
@Module
@InstallIn(SingletonComponent::class)
object InterceptorModule {

    @Provides
    @Singleton
    fun provideUserAgentInterceptor(): UserAgentInterceptor = UserAgentInterceptor(
        userAgent = UserAgentInterceptor.defaultUserAgent(BuildConfig.VERSION_NAME),
    )

    @Provides
    @Singleton
    fun provideAuthInterceptor(credentialProvider: NetworkCredentialProvider): AuthInterceptor =
        AuthInterceptor(credentialProvider)

    @Provides
    @Singleton
    fun provideBangumiBaseUrlInterceptor(configProvider: BangumiNetworkConfigProvider): BangumiBaseUrlInterceptor =
        BangumiBaseUrlInterceptor(configProvider)

    @Provides
    @Singleton
    fun provideRateLimiterRegistry(): RateLimiterRegistry = RateLimiterRegistry.default()

    @Provides
    @Singleton
    fun provideRateLimitInterceptor(registry: RateLimiterRegistry): RateLimitInterceptor =
        RateLimitInterceptor(registry)

    @Provides
    @Singleton
    fun provideTimeoutInterceptor(): TimeoutInterceptor = TimeoutInterceptor()
}
