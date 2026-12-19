package com.acgcompass.data.backup

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/** 导入备份的大小上限：不超过时原样读完，超过时停下并标记。 */
class SizeLimitedInputStreamTest : StringSpec({
    "a file within the limit is read completely" {
        val data = ByteArray(1000) { it.toByte() }
        val limited = SizeLimitedInputStream(data.inputStream(), maxBytes = 1000)
        limited.readBytes() shouldBe data
        limited.exceeded shouldBe false
    }

    "reading past the limit stops with a clear error" {
        val limited = SizeLimitedInputStream(ByteArray(5000).inputStream(), maxBytes = 1000)
        shouldThrow<SizeLimitedInputStream.TooLargeException> { limited.buffered().readBytes() }
        limited.exceeded shouldBe true
    }

    "single-byte reads are counted too" {
        val limited = SizeLimitedInputStream(ByteArray(10).inputStream(), maxBytes = 3)
        repeat(3) { limited.read() }
        shouldThrow<SizeLimitedInputStream.TooLargeException> { limited.read() }
    }
})
