package com.acgcompass.data.update

import com.acgcompass.BuildConfig
import com.acgcompass.core.common.AppInfo
import com.acgcompass.core.network.HttpClientFactory
import com.acgcompass.core.network.HttpTimeouts
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class UpdateModule {

    @Binds
    abstract fun bindApkInspector(impl: AndroidApkInspector): ApkInspector

    @Binds
    abstract fun bindUpdateInstaller(impl: AndroidUpdateInstaller): UpdateInstaller

    companion object {
        /** 只有正式包检查更新：预览包（`.preview`）和调试包不检查，免得被换成正式版。 */
        private const val OFFICIAL_APPLICATION_ID = "com.kaguraaya.hoshimi"

        @Provides
        @Singleton
        fun provideUpdateConfig(): UpdateConfig = UpdateConfig(
            enabled = BuildConfig.APPLICATION_ID == OFFICIAL_APPLICATION_ID && !BuildConfig.DEBUG,
            currentVersionName = BuildConfig.VERSION_NAME,
        )

        @Provides
        fun provideUpdateEndpoints(): UpdateEndpoints = UpdateEndpoints.GITHUB

        /**
         * 单独的网络客户端：不装应用里的任何拦截器（不带登录凭据、不进缓存），关掉自动跳转，
         * 由 [UpdateHttp] 逐跳检查域名。
         */
        @Provides
        @Singleton
        fun provideUpdateHttp(endpoints: UpdateEndpoints): UpdateHttp {
            val client = HttpClientFactory.build(timeouts = HttpTimeouts.IMAGE)
                .newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
            return UpdateHttp(client, endpoints, "Hoshimi-Android/${BuildConfig.VERSION_NAME} (${AppInfo.UA_CONTACT})")
        }
    }
}
