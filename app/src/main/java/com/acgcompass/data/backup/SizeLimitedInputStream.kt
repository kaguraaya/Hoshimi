package com.acgcompass.data.backup

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream

/**
 * 读到超过 [maxBytes] 字节就停下的输入流，用来给导入备份设上限：
 * 选错了一个很大的文件时，给出清楚的提示，而不是把整个文件读进内存、拖到内存不够。
 * 超限时抛 [TooLargeException]，并把 [exceeded] 置为 true，调用方据此给出提示。
 */
class SizeLimitedInputStream(input: InputStream, private val maxBytes: Long) : FilterInputStream(input) {
    private var count = 0L

    /** 是否已经超过上限。 */
    var exceeded: Boolean = false
        private set

    override fun read(): Int {
        val b = super.read()
        if (b >= 0) add(1)
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = super.read(b, off, len)
        if (n > 0) add(n.toLong())
        return n
    }

    override fun skip(n: Long): Long {
        val skipped = super.skip(n)
        if (skipped > 0) add(skipped)
        return skipped
    }

    override fun markSupported(): Boolean = false

    private fun add(n: Long) {
        count += n
        if (count > maxBytes) {
            exceeded = true
            throw TooLargeException(maxBytes)
        }
    }

    /** 读到的内容超过上限。 */
    class TooLargeException(maxBytes: Long) : IOException("超过 $maxBytes 字节")
}
