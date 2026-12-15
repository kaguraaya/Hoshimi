package com.acgcompass.data.connectivity

import com.acgcompass.domain.connectivity.ConnectionTester
import com.acgcompass.domain.connectivity.NetworkCapabilityChecker
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class ConnectionModule {
    @Binds
    @Singleton
    abstract fun bindConnectionTester(implementation: ConnectionTesterImpl): ConnectionTester

    @Binds
    @Singleton
    abstract fun bindNetworkCapabilityChecker(implementation: NetworkCapabilityCheckerImpl): NetworkCapabilityChecker

    @Binds
    @Singleton
    abstract fun bindOAuthRelaySwitch(
        implementation: com.acgcompass.data.remote.bangumi.BangumiOAuthRelaySwitchImpl,
    ): com.acgcompass.data.remote.bangumi.BangumiOAuthRelaySwitch
}
