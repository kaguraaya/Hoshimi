package com.acgcompass.feature.settings

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain

/** 登录中转的两段说明要如实写出访问日志：中转服务本身不存数据，但托管平台可能保留访问日志。 */
class RelayPrivacyWordingTest : StringSpec({
    "经登录中转同步的说明写明不保存收藏、服务商可能保留访问日志，不再说只转发不保存" {
        BANGUMI_SYNC_RELAY_DESCRIPTION shouldContain "不保存你的收藏"
        BANGUMI_SYNC_RELAY_DESCRIPTION shouldContain "可能保留你的访问日志"
        BANGUMI_SYNC_RELAY_DESCRIPTION shouldNotContain "只转发、不保存"
    }

    "登录中转的说明写明不保存账号密码和令牌、服务商可能保留访问日志" {
        BANGUMI_RELAY_DESCRIPTION shouldContain "不保存账号密码和令牌"
        BANGUMI_RELAY_DESCRIPTION shouldContain "可能保留你的访问日志"
    }
})
