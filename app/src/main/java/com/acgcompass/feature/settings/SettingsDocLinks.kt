package com.acgcompass.feature.settings

import com.acgcompass.data.credential.SourceId

/**
 * 各数据源**官方公开文档**链接。
 *
 * 这些仅为公开 API 文档入口，**绝不**包含任何 key / token / secret / OAuth client 私有信息
 * 。用于设置卡片的「查看文档」入口与连接测试失败时的引导。
 *
 * 接入前应核验各数据源的最新官方文档；此处链接为官方文档主页。
 */
object SettingsDocLinks {
    /** Bangumi 官方 API 文档。 */
    const val BANGUMI = "https://bangumi.github.io/api/"

    /** AniList 官方 API 文档（GraphQL）。 */
    const val ANILIST = "https://docs.anilist.co/"

    /** Jikan 官方 API 文档（非官方 MAL，免 key）。 */
    const val JIKAN = "https://docs.api.jikan.moe/"

    /** Tenrai public API endpoint and compatibility reference. */
    const val TENRAI = "https://api.tenrai.org/v1/"

    /** MyAnimeList 官方 API 文档（OAuth2）。 */
    const val MAL = "https://myanimelist.net/apiconfig/references/api/v2"

    /** VNDB 官方 API 文档（HTTP API / Kana）。 */
    const val VNDB = "https://api.vndb.org/kana"

    /** Bangumi 生成个人 Access Token 的页面（先登录，再跳到生成页）。 */
    const val BANGUMI_TOKEN = "https://next.bgm.tv/demo/login?backTo=%2Fdemo%2Faccess-token"

    /** MyAnimeList 创建应用、拿 Client ID 的页面。 */
    const val MAL_CLIENT_ID = "https://myanimelist.net/apiconfig"

    /** VNDB 生成 API Token 的页面（API 文档里写明的地址，会跳到自己的「Applications」页）。 */
    const val VNDB_TOKEN = "https://vndb.org/u/tokens"

    /** 各 AI 服务商创建 API Key 的页面。 */
    const val OPENAI_KEYS = "https://platform.openai.com/api-keys"
    const val GEMINI_KEYS = "https://aistudio.google.com/apikey"
    const val DEEPSEEK_KEYS = "https://platform.deepseek.com/api_keys"
    const val OPENROUTER_KEYS = "https://openrouter.ai/settings/keys"

    /** 按 [SourceId] 取文档链接。 */
    fun forSource(source: SourceId): String = when (source) {
        SourceId.BANGUMI -> BANGUMI
        SourceId.ANILIST -> ANILIST
        SourceId.JIKAN -> JIKAN
        SourceId.MAL -> MAL
        SourceId.VNDB -> VNDB
        // AI Provider 使用独立设置卡片；此分支不应由数据源卡片调用。
        SourceId.AI_PROVIDER -> ""
    }
}
