package com.acgcompass.feature.network

import com.acgcompass.domain.connectivity.NetworkCheckItem
import com.acgcompass.domain.connectivity.NetworkCheckResult
import com.acgcompass.domain.connectivity.NetworkCheckState
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain

/** 网络状况页的状态写「正常 / 异常」，建议里也不用「能连上 / 连不上」这类口语。 */
class NetworkStatusWordingTest : StringSpec({
    fun result(item: NetworkCheckItem, state: NetworkCheckState, route: String? = null) =
        NetworkCheckResult(item, state, "", route = route)

    "badges read 正常 and 异常" {
        NetworkCheckState.OK.badgeText() shouldBe "正常"
        NetworkCheckState.FAILED.badgeText() shouldBe "异常"
        NetworkCheckState.RUNNING.badgeText() shouldBe "检测中"
        NetworkCheckState.SKIPPED.badgeText() shouldBe "跳过"
    }

    "suggestions use the same wording" {
        val switchable = networkSuggestion(
            mapOf(
                NetworkCheckItem.PUBLIC to result(NetworkCheckItem.PUBLIC, NetworkCheckState.FAILED),
                NetworkCheckItem.ALTERNATE to result(NetworkCheckItem.ALTERNATE, NetworkCheckState.OK, "社区反代（第三方）"),
            ),
        )!!
        switchable shouldContain "现在用的 API 地址连接异常，但社区反代（第三方）正常"
        val publicOnly = networkSuggestion(
            mapOf(NetworkCheckItem.PUBLIC to result(NetworkCheckItem.PUBLIC, NetworkCheckState.FAILED)),
        )!!
        val commentsOnly = networkSuggestion(
            mapOf(NetworkCheckItem.COMMENTS to result(NetworkCheckItem.COMMENTS, NetworkCheckState.FAILED)),
        )!!
        commentsOnly shouldContain "短评连接异常"
        listOf(switchable, publicOnly, commentsOnly).forEach {
            it shouldNotContain "连不上"
            it shouldNotContain "能连上"
        }
    }
})
