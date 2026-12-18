package com.acgcompass.feature.settings

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.string.shouldContain

/** 自定义 Bangumi API 地址只收 https://。 */
class CustomUrlProblemTest : StringSpec({
    "https addresses are accepted" {
        customUrlProblem("https://api.example.org/").shouldBeNull()
        customUrlProblem("HTTPS://api.example.org").shouldBeNull()
    }

    "plain http addresses are refused with the reason" {
        customUrlProblem("http://api.example.org/").shouldNotBeNull() shouldContain "https://"
    }

    "anything else is refused" {
        customUrlProblem("api.example.org").shouldNotBeNull()
        customUrlProblem("https://").shouldNotBeNull()
        customUrlProblem("").shouldNotBeNull()
    }
})
