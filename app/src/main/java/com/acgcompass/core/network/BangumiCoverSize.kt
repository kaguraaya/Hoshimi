package com.acgcompass.core.network

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private const val OFFICIAL_IMAGE_HOST = "lain.bgm.tv"
private const val COMMUNITY_IMAGE_HOST = "bgmimg.anibt.net"

/** 支持 `/r/{宽度}/pic/...` 取缩小版的 Bangumi 图床：官方，以及内置社区反代改写后的地址（两家路径相同）。 */
private val COVER_HOSTS = setOf(OFFICIAL_IMAGE_HOST, COMMUNITY_IMAGE_HOST)

private const val SMALL_WIDTH = 200
private const val MEDIUM_WIDTH = 400
private const val LARGE_WIDTH = 800

/** 图床提供的缩小档（按宽度，最宽不超过原图）。 */
private val RESIZE_WIDTHS = intArrayOf(SMALL_WIDTH, MEDIUM_WIDTH, LARGE_WIDTH)

private const val COVER_PATH = "/pic/cover/l/"

/**
 * 按显示需要的像素宽度挑 Bangumi 封面的缩小版：取不小于需要宽度的最小一档（200 / 400 / 800），
 * 比 800 还宽就用原图，所以不会因为缩小而发糊。不是 Bangumi 封面原图地址时返回 null（保持原样）。
 */
fun bangumiCoverForWidth(url: String, requiredWidthPx: Int): String? {
    val cover = url.toHttpUrlOrNull()?.takeIf { it.host in COVER_HOSTS && it.encodedPath.startsWith(COVER_PATH) }
    val width = RESIZE_WIDTHS.firstOrNull { it >= requiredWidthPx }
    return if (cover == null || width == null) {
        null
    } else {
        cover.newBuilder().encodedPath("/r/$width${cover.encodedPath}").build().toString()
    }
}

/**
 * 封面按「填满裁切」显示时需要的原图宽度。封面大多是竖版（宽高比 3:4 左右或更窄），宽度够就不糊；
 * 横版封面会按高度裁，所以高度也换算成 3:4 下的宽度一起比较。
 */
fun requiredCoverWidth(widthPx: Int, heightPx: Int?): Int =
    maxOf(widthPx, heightPx?.let { it * COVER_ASPECT_WIDTH / COVER_ASPECT_HEIGHT } ?: 0)

private const val COVER_ASPECT_WIDTH = 3
private const val COVER_ASPECT_HEIGHT = 4

/**
 * 当前 Bangumi API 地址对应的图床：官方 API → `lain.bgm.tv`，内置社区反代 → `bgmimg.anibt.net`，其它地址不指定。
 * 作品资料里存的封面地址取决于当时走的是哪个 API，换了地址以后旧地址可能在现在的网络里打不开。
 */
fun bangumiImageHostFor(apiHost: String?): String? = when (apiHost) {
    "api.bgm.tv" -> OFFICIAL_IMAGE_HOST
    "bgmapi.anibt.net" -> COMMUNITY_IMAGE_HOST
    else -> null
}

/**
 * 把 Bangumi 图片地址换到 [imageHost]（两家图床路径相同），并统一用 https（系统默认不允许明文请求）。
 * 不是这两家的图片、没有指定图床，或已经是目标图床上的 https 地址时返回 null。
 */
fun bangumiImageOnHost(url: String, imageHost: String?): String? {
    val parsed = url.toHttpUrlOrNull()
    val movable = parsed != null && imageHost != null && parsed.host in COVER_HOSTS &&
        (parsed.host != imageHost || !parsed.isHttps)
    return if (movable) parsed!!.newBuilder().scheme("https").host(imageHost!!).build().toString() else null
}

/**
 * Bangumi 图片在磁盘缓存里的键：不论地址在哪家图床、http 还是 https，都按官方图床的 https 地址算，
 * 两家图床的同一张图只存一份，换了 API 地址也不用重新下载。不是这两家的图片时返回 null。
 * 用官方 API 时，键就是图片地址本身。
 */
fun bangumiImageCacheKey(url: String): String? = url.toHttpUrlOrNull()
    ?.takeIf { it.host in COVER_HOSTS }
    ?.newBuilder()?.scheme("https")?.host(OFFICIAL_IMAGE_HOST)?.build()?.toString()

/** 是否是两家 Bangumi 图床（官方、内置社区反代）上的图片。 */
fun isBangumiImage(url: String): Boolean = url.toHttpUrlOrNull()?.host in COVER_HOSTS

/** 另一家 Bangumi 图床：官方 ↔ 社区反代；不是 Bangumi 图片时返回 null。 */
fun otherBangumiImageHost(url: String): String? = when (url.toHttpUrlOrNull()?.host) {
    OFFICIAL_IMAGE_HOST -> COMMUNITY_IMAGE_HOST
    COMMUNITY_IMAGE_HOST -> OFFICIAL_IMAGE_HOST
    else -> null
}
