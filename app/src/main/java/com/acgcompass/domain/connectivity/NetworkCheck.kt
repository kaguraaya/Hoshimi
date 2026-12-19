package com.acgcompass.domain.connectivity

import com.acgcompass.core.network.NetworkCapability

/** 网络状况页逐项检测的项目，顺序即页面上的顺序。 */
enum class NetworkCheckItem(
    val title: String,
    /** 对应的日常请求能力；用来显示「最近成功 / 出错」。没有对应能力的为 `null`。 */
    val capability: NetworkCapability?,
    /** 这项连不上时，哪些功能还能用。 */
    val fallbackHint: String,
) {
    PUBLIC(
        "公共作品资料",
        NetworkCapability.BANGUMI_PUBLIC,
        "已经存在本机的作品资料、你的收藏和评分仍然能看；可以在设置里换一个 Bangumi API 地址试试。",
    ),
    STAFF(
        "Staff 与角色",
        NetworkCapability.BANGUMI_STAFF,
        "详情页其它内容不受影响，Staff 和角色那一栏会显示暂时拿不到。",
    ),
    COMMENTS(
        "公共短评",
        NetworkCapability.BANGUMI_COMMENTS,
        "详情页其它内容不受影响；短评那一栏会显示连接失败，可以稍后重试。短评只能从 next.bgm.tv 获取，" +
            "社区反代不提供短评，所以换 API 地址也帮不上；打不开 next.bgm.tv 的网络里暂时看不了短评。",
    ),
    LOGIN(
        "登录页",
        NetworkCapability.BANGUMI_LOGIN,
        "不登录也能搜索、评分、生成口味画像和看推荐，以后网络好了再登录；也可以在设置里手动填 Token。",
    ),
    ACCOUNT(
        "个人同步",
        NetworkCapability.BANGUMI_ACCOUNT,
        "本机的收藏和评分不受影响，连上以后会接着同步。",
    ),
    SYNC_RELAY(
        "个人同步中转",
        null,
        "只影响经登录中转同步收藏；关掉这个选项后收藏按 API 地址设置同步，本机的收藏和评分不受影响。",
    ),
    ALTERNATE(
        "另一个 API 地址",
        null,
        "只是对照：看看换一个地址是否正常。不带你的 Token，也不会自动切换。",
    ),
    ANILIST("AniList", NetworkCapability.ANILIST, "只影响 AniList 评分的补充，Bangumi 资料不受影响。"),
    TENRAI("Tenrai（MAL 评分）", NetworkCapability.TENRAI, "只影响 MAL 评分的补充，Bangumi 资料不受影响。"),
    MAL("MyAnimeList 官方", NetworkCapability.MAL, "只影响 MAL 官方接口，Bangumi 资料不受影响。"),
    VNDB("VNDB", NetworkCapability.VNDB, "只影响视觉小说页，动画相关功能不受影响。"),
}

enum class NetworkCheckState { RUNNING, OK, FAILED, SKIPPED }

/** 一项检测的结果。 */
data class NetworkCheckResult(
    val item: NetworkCheckItem,
    val state: NetworkCheckState,
    /** 一句结果说明，例如「用时 320 毫秒」「超时（超过 12 秒没有回应）」。 */
    val detail: String,
    /** 实际访问的域名。 */
    val host: String? = null,
    /** 访问的是谁的服务器，例如「Bangumi 官方」「社区反代（第三方）」「登录中转服务」。 */
    val route: String? = null,
    val durationMs: Long? = null,
)

/** 逐项检测公共资料、Staff、短评、登录页、个人同步、另一个 API 地址和其它评分源的连接是否正常。 */
interface NetworkCapabilityChecker {
    /** 要检测的项目（按当前设置跳过未启用的来源）。 */
    suspend fun items(): List<NetworkCheckItem>

    suspend fun check(item: NetworkCheckItem): NetworkCheckResult
}
